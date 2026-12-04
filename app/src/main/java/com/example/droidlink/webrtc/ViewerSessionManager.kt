package com.example.droidlink.webrtc

import android.content.Context
import android.util.Log
import com.example.droidlink.data.DroidLinkDefaults
import com.example.droidlink.data.DroidLinkRepository
import com.example.droidlink.data.FirestoreSignalingRepository
import com.example.droidlink.data.GlobalAction
import com.example.droidlink.data.RemoteCommand
import com.example.droidlink.data.SignalingMode
import com.example.droidlink.data.ViewerConnectionPhase
import com.example.droidlink.data.ViewerSessionState
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.util.Collections

class ViewerSessionManager(
    private val appContext: Context,
    private val firestore: FirebaseFirestore
) {

    companion object {
        private const val TAG = "ViewerSessionManager"

        @Volatile
        private var webrtcInitialized = false
    }

    private val lock = Any()
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signalingRepo = FirestoreSignalingRepository(firestore)

    private val _state = MutableStateFlow(ViewerSessionState())
    val state: StateFlow<ViewerSessionState> = _state.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var ws: WebSocket? = null
    private var okHttpClient: OkHttpClient? = null
    private var signalingJob: Job? = null

    @Volatile
    private var currentMode = SignalingMode.FIREBASE_CLOUD

    @Volatile
    private var activeRoomId = DroidLinkDefaults.DEFAULT_ROOM_ID

    @Volatile
    private var currentHostUid = ""

    @Volatile
    private var offerHandled = false

    @Volatile
    private var remoteDescriptionSet = false

    private val seenHostCandidateIds: MutableSet<String> =
        Collections.synchronizedSet(mutableSetOf())
    private val pendingRemoteCandidates: MutableList<IceCandidate> =
        Collections.synchronizedList(mutableListOf())
    private val pendingLocalCandidates: MutableList<IceCandidate> =
        Collections.synchronizedList(mutableListOf())

    val eglContext: EglBase.Context?
        get() = eglBase?.eglBaseContext

    fun connect(
        signalingMode: SignalingMode,
        wsUrl: String,
        roomId: String,
        pin: String
    ) {
        disconnect()

        currentMode = signalingMode
        val cleanUrl = wsUrl.trim().ifEmpty { DroidLinkDefaults.DEFAULT_WS_URL }
        val cleanRoom = roomId.trim().ifEmpty { DroidLinkDefaults.DEFAULT_ROOM_ID }
        val cleanPin = pin.trim()
        activeRoomId = cleanRoom

        if (signalingMode == SignalingMode.FIREBASE_CLOUD) {
            connectViaFirebase(cleanRoom, cleanPin)
        } else {
            connectViaWebSocket(cleanUrl, cleanRoom, cleanPin)
        }
    }

    private fun connectViaFirebase(cleanRoom: String, cleanPin: String) {
        synchronized(lock) {
            initFactoryLocked()
            _state.value = ViewerSessionState(
                phase = ViewerConnectionPhase.CONNECTING_SIGNALING,
                statusDetail = "Joining cloud room \"$cleanRoom\"..."
            )
        }

        signalingJob = sessionScope.launch {
            val joinResult = signalingRepo.joinRoomAsViewer(cleanRoom, cleanPin)
            joinResult.onFailure { err ->
                _state.value = ViewerSessionState(
                    phase = ViewerConnectionPhase.ERROR,
                    statusDetail = "Unable to join room",
                    errorMessage = err.localizedMessage ?: "Failed to join cloud room"
                )
                return@launch
            }

            val joinedRoomId = joinResult.getOrNull() ?: cleanRoom
            activeRoomId = joinedRoomId
            ensurePeerConnection()

            _state.update {
                it.copy(
                    phase = ViewerConnectionPhase.WAITING_FOR_HOST,
                    statusDetail = "Waiting for Android host in \"$joinedRoomId\"..."
                )
            }

            // Collect trickle ICE candidates from host
            launch {
                try {
                    signalingRepo.observeHostCandidates(joinedRoomId).collect { candidates ->
                        for (record in candidates) {
                            if (seenHostCandidateIds.add(record.id)) {
                                addOrQueueRemoteCandidate(
                                    IceCandidate(
                                        record.sdpMid,
                                        record.sdpMLineIndex,
                                        record.candidate
                                    )
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Host candidate listener failed", e)
                }
            }

            // Observe room document for offer SDP
            try {
                signalingRepo.observeRoomForViewer(joinedRoomId).collect { room ->
                    if (room == null) {
                        _state.value = ViewerSessionState(
                            phase = ViewerConnectionPhase.DISCONNECTED,
                            statusDetail = "Host closed room \"$joinedRoomId\"",
                            errorMessage = "Host ended the session or closed room \"$joinedRoomId\"."
                        )
                        disconnect(preserveError = true)
                        return@collect
                    }

                    if (room.hostUid.isNotEmpty() && currentHostUid.isEmpty()) {
                        currentHostUid = room.hostUid
                        flushPendingLocalCandidates(joinedRoomId, room.hostUid)
                    }

                    if (room.status == "offering" && room.offerSdp.isNotEmpty() && !offerHandled) {
                        offerHandled = true
                        _state.update {
                            it.copy(
                                phase = ViewerConnectionPhase.NEGOTIATING,
                                statusDetail = "Received offer. Connecting P2P..."
                            )
                        }
                        handleOffer(room.offerSdp)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        phase = ViewerConnectionPhase.ERROR,
                        statusDetail = "Cloud signaling failed",
                        errorMessage = e.localizedMessage ?: "Firestore room listener error"
                    )
                }
                disconnect(preserveError = true)
            }
        }
    }

    private fun connectViaWebSocket(cleanUrl: String, cleanRoom: String, cleanPin: String) {
        val request = try {
            Request.Builder().url(cleanUrl).build()
        } catch (e: Exception) {
            _state.value = ViewerSessionState(
                phase = ViewerConnectionPhase.ERROR,
                statusDetail = "Invalid signaling URL",
                errorMessage = e.message ?: "Invalid WebSocket URL"
            )
            return
        }

        synchronized(lock) {
            initFactoryLocked()
            _state.value = ViewerSessionState(
                phase = ViewerConnectionPhase.CONNECTING_SIGNALING,
                statusDetail = "Connecting to WebSocket..."
            )

            val client = okHttpClient ?: OkHttpClient().also { okHttpClient = it }
            ws = client.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(
                            JSONObject().apply {
                                put("type", "join")
                                put("roomId", cleanRoom)
                                put("role", "viewer")
                                if (cleanPin.isNotEmpty()) put("pin", cleanPin)
                            }.toString()
                        )
                        _state.update {
                            it.copy(
                                phase = ViewerConnectionPhase.WAITING_FOR_HOST,
                                statusDetail = "Waiting for Android host..."
                            )
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        try {
                            val msg = JSONObject(text)
                            when (msg.optString("type")) {
                                "auth-error" -> {
                                    val err = msg.optString("message", "Invalid room PIN")
                                    _state.update {
                                        it.copy(
                                            phase = ViewerConnectionPhase.ERROR,
                                            statusDetail = err,
                                            errorMessage = err
                                        )
                                    }
                                    disconnect(preserveError = true)
                                }

                                "offer" -> {
                                    _state.update {
                                        it.copy(
                                            phase = ViewerConnectionPhase.NEGOTIATING,
                                            statusDetail = "Received offer. Connecting P2P..."
                                        )
                                    }
                                    handleOffer(msg.getString("sdp"))
                                }

                                "ice-candidate" -> {
                                    val c = msg.optJSONObject("candidate") ?: return
                                    addOrQueueRemoteCandidate(
                                        IceCandidate(
                                            c.optString("sdpMid"),
                                            c.optInt("sdpMLineIndex"),
                                            c.getString("candidate")
                                        )
                                    )
                                }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Error handling signaling message", e)
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        if (code == 4001) {
                            _state.update {
                                it.copy(
                                    phase = ViewerConnectionPhase.ERROR,
                                    statusDetail = reason.ifEmpty { "Invalid room PIN" },
                                    errorMessage = reason.ifEmpty { "Invalid room PIN" }
                                )
                            }
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        _state.update {
                            it.copy(
                                phase = ViewerConnectionPhase.ERROR,
                                statusDetail = "Signaling failed",
                                errorMessage = buildWebSocketFailureMessage(t, response)
                            )
                        }
                    }
                }
            )
        }
    }

    private fun buildWebSocketFailureMessage(t: Throwable, response: Response?): String {
        val raw = t.message ?: "Unable to connect to signaling server"
        return when {
            response != null && raw.contains("Sec-WebSocket-Accept", ignoreCase = true) ->
                "Server returned HTTP ${response.code} without a WebSocket upgrade (missing Sec-WebSocket-Accept). Switch to Firebase Cloud or verify your custom wss:// server."
            response != null ->
                "HTTP ${response.code}: $raw"
            raw.contains("Sec-WebSocket-Accept", ignoreCase = true) ->
                "Server did not complete WebSocket handshake (missing Sec-WebSocket-Accept). Switch to Firebase Cloud or use an active wss:// server."
            else -> raw
        }
    }

    private fun initFactoryLocked() {
        if (!webrtcInitialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .createInitializationOptions()
            )
            webrtcInitialized = true
        }
        val egl = eglBase ?: EglBase.create(null, EglBase.CONFIG_PLAIN).also { eglBase = it }
        if (factory == null) {
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
        }
    }

    private fun ensurePeerConnection() {
        synchronized(lock) {
            if (peerConnection != null) return
            val pcFactory = factory ?: return

            val iceServers = listOf(
                PeerConnection.IceServer.builder(DroidLinkDefaults.STUN_SERVER).createIceServer()
            )
            val rtcConfig = PeerConnection.RTCConfiguration(iceServers)

            peerConnection = pcFactory.createPeerConnection(
                rtcConfig,
                object : PeerConnection.Observer {
                    override fun onIceCandidate(candidate: IceCandidate) {
                        if (currentMode == SignalingMode.FIREBASE_CLOUD) {
                            val hostUid = currentHostUid
                            if (hostUid.isNotEmpty()) {
                                sessionScope.launch {
                                    signalingRepo.sendViewerCandidate(activeRoomId, hostUid, candidate)
                                }
                            } else {
                                pendingLocalCandidates.add(candidate)
                            }
                        } else {
                            ws?.send(
                                JSONObject().apply {
                                    put("type", "ice-candidate")
                                    put(
                                        "candidate",
                                        JSONObject().apply {
                                            put("candidate", candidate.sdp)
                                            put("sdpMid", candidate.sdpMid)
                                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                                        }
                                    )
                                }.toString()
                            )
                        }
                    }

                    override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
                        val track = receiver?.track()
                        if (track is VideoTrack) {
                            _remoteVideoTrack.value = track
                        }
                    }

                    override fun onAddStream(stream: MediaStream?) {
                        val track = stream?.videoTracks?.firstOrNull()
                        if (track != null) {
                            _remoteVideoTrack.value = track
                        }
                    }

                    override fun onDataChannel(dc: DataChannel?) {
                        dataChannel = dc
                        val syncState: () -> Unit = {
                            val st = dc?.state()
                            val isOpen = st == DataChannel.State.OPEN
                            DroidLinkRepository.addDebugLog("Viewer", "DataChannel state -> $st")
                            _state.update {
                                it.copy(
                                    dataChannelOpen = isOpen,
                                    phase = if (isOpen) ViewerConnectionPhase.CONNECTED else it.phase,
                                    statusDetail = if (isOpen) "P2P Connected" else "DataChannel ${st?.name?.lowercase() ?: "closed"}"
                                )
                            }
                        }
                        dc?.registerObserver(object : DataChannel.Observer {
                            override fun onBufferedAmountChange(prev: Long) {}
                            override fun onMessage(buffer: DataChannel.Buffer) {
                                runCatching {
                                    val bytes = ByteArray(buffer.data.remaining())
                                    buffer.data.get(bytes)
                                    val raw = String(bytes, Charsets.UTF_8)
                                    DroidLinkRepository.addDebugLog("Viewer", "RX host: $raw")
                                    val msg = JSONObject(raw)
                                    if (msg.optString("type") == "host-status") {
                                        val ok = msg.optBoolean("ok", true)
                                        val detail = msg.optString("message")
                                        if (detail.isNotEmpty()) {
                                            _state.update {
                                                it.copy(
                                                    statusDetail = detail,
                                                    errorMessage = if (ok) null else detail
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            override fun onStateChange() {
                                syncState()
                            }
                        })
                        if (dc != null && dc.state() == DataChannel.State.OPEN) {
                            syncState()
                        }
                    }

                    override fun onIceConnectionChange(iceState: PeerConnection.IceConnectionState?) {
                        DroidLinkRepository.addDebugLog("Viewer", "ICE state -> $iceState")
                        when (iceState) {
                            PeerConnection.IceConnectionState.CONNECTED,
                            PeerConnection.IceConnectionState.COMPLETED -> {
                                _state.update {
                                    it.copy(
                                        phase = ViewerConnectionPhase.CONNECTED,
                                        statusDetail = "WebRTC: Connected"
                                    )
                                }
                                if (currentMode == SignalingMode.FIREBASE_CLOUD) {
                                    sessionScope.launch {
                                        signalingRepo.updateViewerConnectedStatus(activeRoomId)
                                    }
                                }
                            }

                            PeerConnection.IceConnectionState.DISCONNECTED,
                            PeerConnection.IceConnectionState.FAILED -> {
                                _state.update {
                                    it.copy(
                                        phase = ViewerConnectionPhase.ERROR,
                                        statusDetail = "WebRTC: ${iceState.name.lowercase()}",
                                        dataChannelOpen = false
                                    )
                                }
                            }

                            else -> Unit
                        }
                    }

                    override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
                    override fun onIceConnectionReceivingChange(b: Boolean) {}
                    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
                    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
                    override fun onRemoveStream(s: MediaStream?) {}
                    override fun onRenegotiationNeeded() {}
                }
            )
        }
    }

    private fun addOrQueueRemoteCandidate(candidate: IceCandidate) {
        synchronized(lock) {
            val pc = peerConnection
            if (pc != null && remoteDescriptionSet) {
                pc.addIceCandidate(candidate)
            } else {
                pendingRemoteCandidates.add(candidate)
            }
        }
    }

    private fun flushPendingRemoteCandidatesLocked() {
        val pc = peerConnection ?: return
        val copy = pendingRemoteCandidates.toList()
        pendingRemoteCandidates.clear()
        for (candidate in copy) {
            pc.addIceCandidate(candidate)
        }
    }

    private fun flushPendingLocalCandidates(roomId: String, hostUid: String) {
        val copy = synchronized(pendingLocalCandidates) {
            val list = pendingLocalCandidates.toList()
            pendingLocalCandidates.clear()
            list
        }
        if (copy.isEmpty()) return
        sessionScope.launch {
            for (candidate in copy) {
                signalingRepo.sendViewerCandidate(roomId, hostUid, candidate)
            }
        }
    }

    private fun handleOffer(sdpText: String) {
        ensurePeerConnection()
        val pc = peerConnection ?: return
        val remoteSdp = SessionDescription(SessionDescription.Type.OFFER, sdpText)
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    synchronized(lock) {
                        remoteDescriptionSet = true
                        flushPendingRemoteCandidatesLocked()
                    }
                    pc.createAnswer(
                        object : SimpleSdpObserver() {
                            override fun onCreateSuccess(sdp: SessionDescription) {
                                pc.setLocalDescription(SimpleSdpObserver(), sdp)
                                if (currentMode == SignalingMode.FIREBASE_CLOUD) {
                                    sessionScope.launch {
                                        signalingRepo.publishAnswer(activeRoomId, sdp.description)
                                    }
                                } else {
                                    ws?.send(
                                        JSONObject().apply {
                                            put("type", "answer")
                                            put("sdp", sdp.description)
                                        }.toString()
                                    )
                                }
                            }
                        },
                        MediaConstraints()
                    )
                }
            },
            remoteSdp
        )
    }

    fun sendTap(x: Float, y: Float, durationMs: Long = 80L) {
        sendCommand(RemoteCommand.Tap(x, y, durationMs))
    }

    fun sendSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        sendCommand(RemoteCommand.Swipe(x1, y1, x2, y2, durationMs))
    }

    fun sendGlobal(action: GlobalAction) {
        sendCommand(RemoteCommand.Global(action))
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        sendCommand(RemoteCommand.Text(text))
    }

    fun sendPing() {
        sendCommand(RemoteCommand.Ping)
    }

    fun updateVideoDimensions(width: Int, height: Int) {
        _state.update {
            it.copy(remoteVideoWidth = width, remoteVideoHeight = height)
        }
    }

    private fun sendCommand(command: RemoteCommand) {
        val dc = dataChannel
        val state = dc?.state()
        if (dc == null || state != DataChannel.State.OPEN) {
            DroidLinkRepository.addDebugLog("Viewer", "TX blocked (DC=$state): ${command.toJsonString()}")
            _state.update {
                it.copy(
                    statusDetail = "Control channel not ready (${state?.name?.lowercase() ?: "waiting"})"
                )
            }
            return
        }
        val json = command.toJsonString()
        val bytes = json.toByteArray(Charsets.UTF_8)
        val directBuffer = ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            flip()
        }
        val sent = dc.send(DataChannel.Buffer(directBuffer, false))
        DroidLinkRepository.addDebugLog("Viewer", "TX (sent=$sent): $json")
    }

    fun disconnect(preserveError: Boolean = false) {
        signalingJob?.cancel()
        signalingJob = null

        synchronized(lock) {
            offerHandled = false
            remoteDescriptionSet = false
            currentHostUid = ""
            seenHostCandidateIds.clear()
            pendingRemoteCandidates.clear()
            pendingLocalCandidates.clear()

            _remoteVideoTrack.value = null

            dataChannel?.close()
            dataChannel?.dispose()
            dataChannel = null

            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null

            ws?.close(1000, "Viewer disconnected")
            ws = null
        }

        if (!preserveError) {
            _state.value = ViewerSessionState()
        } else {
            _state.update { it.copy(dataChannelOpen = false) }
        }
    }

    fun destroy() {
        disconnect()
        sessionScope.cancel()
        synchronized(lock) {
            okHttpClient?.dispatcher?.executorService?.shutdown()
            okHttpClient = null

            factory?.dispose()
            factory = null

            eglBase?.release()
            eglBase = null
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) {}
        override fun onSetFailure(err: String?) {}
    }
}
