package com.example.droidlink.data

import androidx.annotation.Keep
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.webrtc.IceCandidate

@Keep
@IgnoreExtraProperties
data class SignalingRoom(
    val hostUid: String = "",
    val viewerUid: String = "",
    val pinHash: String = "",
    val viewerPinHash: String = "",
    val offerSdp: String = "",
    val answerSdp: String = "",
    val status: String = "waiting",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class IceCandidateRecord(
    val id: String = "",
    val senderUid: String = "",
    val hostUid: String = "",
    val viewerUid: String = "",
    val role: String = "",
    val sdpMid: String = "",
    val sdpMLineIndex: Int = 0,
    val candidate: String = "",
    val createdAt: Timestamp? = null
)

class FirestoreSignalingRepository(
    private val firestore: FirebaseFirestore
) {
    private val roomIdRegex = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

    private fun requireUid(): String =
        Firebase.auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google before using Firebase Cloud signaling.")

    private fun validateRoomId(roomId: String): String {
        val trimmed = roomId.trim()
        require(roomIdRegex.matches(trimmed)) {
            "Room ID must be 1-128 characters using letters, numbers, '-' or '_'."
        }
        return trimmed
    }

    suspend fun createOrResetHostRoom(roomIdInput: String, pin: String): Result<String> {
        return try {
            val uid = requireUid()
            val roomId = validateRoomId(roomIdInput)
            val pinHash = hashRoomPin(pin)
            val docRef = firestore.collection("rooms").document(roomId)
            val path = "rooms/$roomId"

            val createPayload = mapOf(
                "hostUid" to uid,
                "viewerUid" to "",
                "pinHash" to pinHash,
                "viewerPinHash" to "",
                "offerSdp" to "",
                "answerSdp" to "",
                "status" to "waiting",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            try {
                docRef.set(createPayload).await()
            } catch (e: FirebaseFirestoreException) {
                if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw e
                }

                // Document already exists (so set() routed to update and failed createdAt check)
                // OR security rules are blocking writes. Try get() to see if this account owns it.
                val existingSnap = try {
                    docRef.get().await()
                } catch (getError: FirebaseFirestoreException) {
                    if (getError.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        handleFirestoreError(getError, OperationType.GET, path)
                        return Result.failure(
                            IllegalStateException(
                                "Room \"$roomId\" is owned by another account, or Firestore security rules have not been published yet."
                            )
                        )
                    }
                    throw getError
                }

                if (!existingSnap.exists() || existingSnap.getString("hostUid") != uid) {
                    handleFirestoreError(e, OperationType.CREATE, path)
                    return Result.failure(
                        IllegalStateException(
                            "Room \"$roomId\" cannot be created. Verify Firestore rules are published or try another Room ID."
                        )
                    )
                }

                deleteHostCandidatesBestEffort(roomId, uid)
                docRef.update(
                    mapOf(
                        "viewerUid" to "",
                        "viewerPinHash" to "",
                        "pinHash" to pinHash,
                        "offerSdp" to "",
                        "answerSdp" to "",
                        "status" to "waiting",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "rooms/${roomIdInput.trim()}")
            Result.failure(e)
        }
    }

    fun observeRoomForHost(roomId: String): Flow<SignalingRoom?> {
        val path = "rooms/$roomId"
        return firestore.collection("rooms").document(roomId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) return@map null
                snapshot.toSignalingRoom()
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.GET, path)
                throw error
            }
    }

    suspend fun publishOffer(roomId: String, offerSdp: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUid()
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "offerSdp" to offerSdp,
                        "status" to "offering",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateHostStatus(roomId: String, status: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUid()
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "status" to status,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendHostCandidate(
        roomId: String,
        viewerUid: String,
        candidate: IceCandidate
    ): Result<Unit> {
        val path = "rooms/$roomId/candidates"
        return try {
            val uid = requireUid()
            if (viewerUid.isBlank()) return Result.success(Unit)
            firestore.collection("rooms").document(roomId)
                .collection("candidates")
                .add(
                    mapOf(
                        "senderUid" to uid,
                        "hostUid" to uid,
                        "viewerUid" to viewerUid,
                        "role" to "host",
                        "sdpMid" to (candidate.sdpMid ?: "").take(64),
                        "sdpMLineIndex" to candidate.sdpMLineIndex.coerceIn(0, 32),
                        "candidate" to candidate.sdp.take(4096),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeViewerCandidates(roomId: String): Flow<List<IceCandidateRecord>> {
        val uid = requireUid()
        val path = "rooms/$roomId/candidates"
        return firestore.collection("rooms").document(roomId)
            .collection("candidates")
            .whereEqualTo("hostUid", uid)
            .snapshots()
            .map { querySnapshot ->
                querySnapshot.documents.mapNotNull { doc ->
                    doc.toIceCandidateRecord()?.takeIf { it.role == "viewer" }
                }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    suspend fun resetRoomForNextViewer(roomId: String, pin: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            val uid = requireUid()
            deleteHostCandidatesBestEffort(roomId, uid)
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "viewerUid" to "",
                        "viewerPinHash" to "",
                        "pinHash" to hashRoomPin(pin),
                        "offerSdp" to "",
                        "answerSdp" to "",
                        "status" to "waiting",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun clearHostCandidates(roomId: String) {
        val uid = Firebase.auth.currentUser?.uid ?: return
        deleteHostCandidatesBestEffort(roomId, uid)
    }

    suspend fun closeHostRoom(roomId: String) {
        val path = "rooms/$roomId"
        try {
            val uid = Firebase.auth.currentUser?.uid ?: return
            deleteHostCandidatesBestEffort(roomId, uid)
            firestore.collection("rooms").document(roomId).delete().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    private suspend fun deleteHostCandidatesBestEffort(roomId: String, hostUid: String) {
        val path = "rooms/$roomId/candidates"
        try {
            val snap = firestore.collection("rooms").document(roomId)
                .collection("candidates")
                .whereEqualTo("hostUid", hostUid)
                .get()
                .await()
            for (doc in snap.documents) {
                doc.reference.delete().await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
        }
    }

    suspend fun joinRoomAsViewer(roomIdInput: String, pin: String): Result<String> {
        val roomId = try {
            validateRoomId(roomIdInput)
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val path = "rooms/$roomId"
        return try {
            val uid = requireUid()
            val viewerPinHash = hashRoomPin(pin)
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "viewerUid" to uid,
                        "viewerPinHash" to viewerPinHash,
                        "status" to "joining",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            val message = when (e.code) {
                FirebaseFirestoreException.Code.NOT_FOUND ->
                    "Room \"$roomId\" not found. Ask the Host to start sharing first."
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Invalid Room PIN, or room \"$roomId\" is already occupied or closed."
                else -> e.localizedMessage ?: "Unable to join cloud room"
            }
            Result.failure(IllegalStateException(message, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeRoomForViewer(roomId: String): Flow<SignalingRoom?> {
        val path = "rooms/$roomId"
        return firestore.collection("rooms").document(roomId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) return@map null
                snapshot.toSignalingRoom()
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.GET, path)
                throw error
            }
    }

    suspend fun publishAnswer(roomId: String, answerSdp: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUid()
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "answerSdp" to answerSdp,
                        "status" to "answering",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateViewerConnectedStatus(roomId: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUid()
            firestore.collection("rooms").document(roomId)
                .update(
                    mapOf(
                        "status" to "connected",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendViewerCandidate(
        roomId: String,
        hostUid: String,
        candidate: IceCandidate
    ): Result<Unit> {
        val path = "rooms/$roomId/candidates"
        return try {
            val uid = requireUid()
            if (hostUid.isBlank()) return Result.success(Unit)
            firestore.collection("rooms").document(roomId)
                .collection("candidates")
                .add(
                    mapOf(
                        "senderUid" to uid,
                        "hostUid" to hostUid,
                        "viewerUid" to uid,
                        "role" to "viewer",
                        "sdpMid" to (candidate.sdpMid ?: "").take(64),
                        "sdpMLineIndex" to candidate.sdpMLineIndex.coerceIn(0, 32),
                        "candidate" to candidate.sdp.take(4096),
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun observeHostCandidates(roomId: String): Flow<List<IceCandidateRecord>> {
        val uid = requireUid()
        val path = "rooms/$roomId/candidates"
        return firestore.collection("rooms").document(roomId)
            .collection("candidates")
            .whereEqualTo("viewerUid", uid)
            .snapshots()
            .map { querySnapshot ->
                querySnapshot.documents.mapNotNull { doc ->
                    doc.toIceCandidateRecord()?.takeIf { it.role == "host" }
                }
            }
            .catch { error ->
                if (error is CancellationException) throw error
                handleFirestoreError(error, OperationType.LIST, path)
                throw error
            }
    }

    private fun DocumentSnapshot.toSignalingRoom(): SignalingRoom? {
        val hostUid = getString("hostUid") ?: return null
        return SignalingRoom(
            hostUid = hostUid,
            viewerUid = getString("viewerUid").orEmpty(),
            pinHash = getString("pinHash").orEmpty(),
            viewerPinHash = getString("viewerPinHash").orEmpty(),
            offerSdp = getString("offerSdp").orEmpty(),
            answerSdp = getString("answerSdp").orEmpty(),
            status = getString("status") ?: "waiting",
            createdAt = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE),
            updatedAt = getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }

    private fun DocumentSnapshot.toIceCandidateRecord(): IceCandidateRecord? {
        val candidate = getString("candidate") ?: return null
        return IceCandidateRecord(
            id = id,
            senderUid = getString("senderUid").orEmpty(),
            hostUid = getString("hostUid").orEmpty(),
            viewerUid = getString("viewerUid").orEmpty(),
            role = getString("role").orEmpty(),
            sdpMid = getString("sdpMid").orEmpty(),
            sdpMLineIndex = (getLong("sdpMLineIndex") ?: 0L).toInt(),
            candidate = candidate,
            createdAt = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        )
    }
}
