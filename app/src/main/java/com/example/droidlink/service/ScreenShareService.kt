package com.example.droidlink.service

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.droidlink.MainActivity
import com.example.droidlink.R
import com.example.droidlink.data.DroidLinkDefaults
import com.example.droidlink.data.DroidLinkRepository
import com.example.droidlink.data.FirestoreSignalingRepository
import com.example.droidlink.data.HostConnectionPhase
import com.example.droidlink.data.SignalingMode
import com.example.droidlink.shizuku.ShizukuControlManager
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import org.webrtc.SdpObserver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoTrack
import java.util.Collections

class ScreenShareService : Service() {

    companion object {
        private const val TAG = "ScreenShareService"
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "p2p_screen_share"

        @Volatile
        private var webrtcInitialized = false

        const val ACTION_START = "com.example.droidlink.ACTION_START_HOST"
        const val ACTION_STOP = "com.example.droidlink.ACTION_STOP_HOST"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_SIGNALING_MODE = "signalingMode"
        const val EXTRA_WS_URL = "wsUrl"
        const val EXTRA_ROOM_ID = "roomId"
        const val EXTRA_PIN = "pin"
    }

    private val pcLock = Any()

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var localVideoTrack: VideoTrack? = null
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: ScreenCapturerAndroid? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var dataChannel: DataChannel? = null
    private var ws: WebSocket? = null
    private var okHttpClient: OkHttpClient? = null

    private var serviceScope: CoroutineScope? = null
    private var signalingJob: Job? = null
    private var disconnectGraceJob: Job? = null
    private var firestoreRepo: FirestoreSignalingRepository? = null

    private var signalingMode = SignalingMode.FIREBASE_CLOUD
    private var roomId = DroidLinkDefaults.DEFAULT_ROOM_ID
    private var wsUrl = DroidLinkDefaults.DEFAULT_WS_URL
    private var pin = ""

    @Volatile
    private var cloudRoomCreated = false

    @Volatile
    private var activeViewerUid = ""

    @Volatile
    private var offerSentForViewer = false

    @Volatile
    private var answerAppliedForViewer = false

    @Volatile
    private var wasDataChannelOpen = false

    @Volatile
    private var lastAppliedAnswerSdp = ""

    @Volatile
    private var lastHandledJoinAt: Timestamp? = null

    @Volatile
    private var sessionGeneration = 0L

    @Volatile
    private var isStopping = false

    private var remoteDescriptionSet = false

    private val seenViewerCandidateIds: MutableSet<String> =
        Collections.synchronizedSet(mutableSetOf())
    private val pendingLocalCandidates: MutableList<IceCandidate> =
        Collections.synchronizedList(mutableListOf())
    private val pendingRemoteCandidates: MutableList<IceCandidate> = mutableListOf()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification()
        ShizukuControlManager.init(applicationContext)

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        if (resultCode != Activity.RESULT_OK) {
            DroidLinkRepository.updateHostState {
                it.copy(
                    isRunning = false,
                    phase = HostConnectionPhase.ERROR,
                    statusDetail = "Screen capture permission denied",
                    errorMessage = "Screen capture permission was not granted."
                )
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }

        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val modeName = intent.getStringExtra(EXTRA_SIGNALING_MODE)
        signalingMode = modeName?.let {
            runCatching { SignalingMode.valueOf(it) }.getOrNull()
        } ?: SignalingMode.FIREBASE_CLOUD

        wsUrl = intent.getStringExtra(EXTRA_WS_URL)?.trim().takeUnless { it.isNullOrEmpty() }
            ?: DroidLinkDefaults.DEFAULT_WS_URL
        roomId = intent.getStringExtra(EXTRA_ROOM_ID)?.trim().takeUnless { it.isNullOrEmpty() }
            ?: DroidLinkDefaults.DEFAULT_ROOM_ID
        pin = intent.getStringExtra(EXTRA_PIN)?.trim() ?: ""

        cleanupResources()
        isStopping = false

        val initialStatus = if (signalingMode == SignalingMode.FIREBASE_CLOUD) {
            "Creating Firebase Cloud room \"$roomId\"..."
        } else {
            "Connecting to WebSocket signaling..."
        }
        DroidLinkRepository.updateHostState {
            it.copy(
                isRunning = true,
                phase = HostConnectionPhase.CONNECTING_SIGNALING,
                roomId = roomId,
                statusDetail = initialStatus,
                errorMessage = null,
                isCapturingScreen = false,
                signalingConnected = false,
                peerConnected = false,
                dataChannelOpen = false,
                commandCount = 0,
                lastCommandLabel = null
            )
        }

        try {
            initWebRTC(data)
            connectSignaling()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start host service", e)
            DroidLinkRepository.updateHostState {
                it.copy(
                    isRunning = false,
                    phase = HostConnectionPhase.ERROR,
                    statusDetail = "Failed to initialize WebRTC",
                    errorMessage = e.message ?: "Unable to start screen capture"
                )
            }
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenShareService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(R.drawable.ic_stat_droidlink)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.notification_stop_action), stopIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun getHostCaptureSize(): Pair<Int, Int> {
        var rawW = 0
        var rawH = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = getSystemService(WindowManager::class.java)
                val bounds = wm.maximumWindowMetrics.bounds
                rawW = bounds.width()
                rawH = bounds.height()
            }
        }
        if (rawW <= 0 || rawH <= 0) {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
            val display = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display?.getRealMetrics(metrics)
            rawW = metrics.widthPixels
            rawH = metrics.heightPixels
        }

        val safeW = rawW.takeIf { it > 0 } ?: 720
        val safeH = rawH.takeIf { it > 0 } ?: 1280
        val shortSide = minOf(safeW, safeH)
        val maxShortSide = 720f
        val scale = if (shortSide > maxShortSide) maxShortSide / shortSide else 1f
        val capW = (((safeW * scale).toInt() / 2) * 2).coerceAtLeast(240)
        val capH = (((safeH * scale).toInt() / 2) * 2).coerceAtLeast(240)
        return capW to capH
    }

    private fun initWebRTC(mediaProjectionData: Intent) {
        if (!webrtcInitialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(applicationContext)
                    .createInitializationOptions()
            )
            webrtcInitialized = true
        }
        val egl = EglBase.create(null, EglBase.CONFIG_RECORDABLE)
        eglBase = egl

        val pcFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        factory = pcFactory

        val capturer = ScreenCapturerAndroid(
            mediaProjectionData,
            object : MediaProjection.Callback() {
                override fun onStop() {
                    DroidLinkRepository.updateHostState {
                        it.copy(
                            isRunning = false,
                            isCapturingScreen = false,
                            signalingConnected = false,
                            peerConnected = false,
                            dataChannelOpen = false
                        )
                    }
                    stopSelf()
                }
            }
        )
        videoCapturer = capturer

        val helper = SurfaceTextureHelper.create("ScreenCaptureThread", egl.eglBaseContext)
        surfaceHelper = helper

        val videoSource = pcFactory.createVideoSource(capturer.isScreencast)
        capturer.initialize(helper, applicationContext, videoSource.capturerObserver)
        val (capW, capH) = getHostCaptureSize()
        capturer.startCapture(capW, capH, 30)

        DroidLinkRepository.updateHostState {
            it.copy(isCapturingScreen = true)
        }

        localVideoTrack = pcFactory.createVideoTrack("screen-track", videoSource)
        resetPeerConnection()
    }

    private fun resetPeerConnection() {
        synchronized(pcLock) {
            val myGeneration = ++sessionGeneration
            disconnectGraceJob?.cancel()
            disconnectGraceJob = null
            wasDataChannelOpen = false
            remoteDescriptionSet = false
            pendingRemoteCandidates.clear()

            dataChannel?.close()
            dataChannel?.dispose()
            dataChannel = null

            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null

            val pcFactory = factory ?: return
            val track = localVideoTrack ?: return

            val iceServers = listOf(
                PeerConnection.IceServer.builder(DroidLinkDefaults.STUN_SERVER).createIceServer()
            )
            val rtcConfig = PeerConnection.RTCConfiguration(iceServers)

            val pc = pcFactory.createPeerConnection(
                rtcConfig,
                object : PeerConnection.Observer {
                    override fun onIceCandidate(candidate: IceCandidate) {
                        if (signalingMode == SignalingMode.FIREBASE_CLOUD) {
                            val viewerUid = activeViewerUid
                            if (viewerUid.isNotEmpty()) {
                                serviceScope?.launch {
                                    firestoreRepo?.sendHostCandidate(roomId, viewerUid, candidate)
                                }
                            } else {
                                pendingLocalCandidates.add(candidate)
                            }
                        } else {
                            val msg = JSONObject().apply {
                                put("type", "ice-candidate")
                                put(
                                    "candidate",
                                    JSONObject().apply {
                                        put("candidate", candidate.sdp)
                                        put("sdpMid", candidate.sdpMid)
                                        put("sdpMLineIndex", candidate.sdpMLineIndex)
                                    }
                                )
                            }
                            ws?.send(msg.toString())
                        }
                    }

                    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                        DroidLinkRepository.addDebugLog("Host", "ICE state -> $state")
                        when (state) {
                            PeerConnection.IceConnectionState.CONNECTED,
                            PeerConnection.IceConnectionState.COMPLETED -> {
                                disconnectGraceJob?.cancel()
                                disconnectGraceJob = null
                                DroidLinkRepository.updateHostState {
                                    it.copy(
                                        phase = HostConnectionPhase.CONNECTED,
                                        peerConnected = true,
                                        statusDetail = "P2P Connected ($roomId)"
                                    )
                                }
                                if (signalingMode == SignalingMode.FIREBASE_CLOUD && cloudRoomCreated) {
                                    serviceScope?.launch {
                                        firestoreRepo?.updateHostStatus(roomId, "connected")
                                    }
                                }
                            }

                            PeerConnection.IceConnectionState.DISCONNECTED -> {
                                if (disconnectGraceJob == null && !isStopping && myGeneration == sessionGeneration) {
                                    disconnectGraceJob = serviceScope?.launch {
                                        delay(1800L)
                                        handleViewerDisconnected(myGeneration)
                                    }
                                }
                            }

                            PeerConnection.IceConnectionState.FAILED,
                            PeerConnection.IceConnectionState.CLOSED -> {
                                if (!isStopping && myGeneration == sessionGeneration) {
                                    serviceScope?.launch {
                                        handleViewerDisconnected(myGeneration)
                                    }
                                }
                            }

                            else -> Unit
                        }
                    }

                    override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
                    override fun onIceConnectionReceivingChange(b: Boolean) {}
                    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
                    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
                    override fun onAddStream(s: MediaStream?) {}
                    override fun onRemoveStream(s: MediaStream?) {}
                    override fun onDataChannel(dc: DataChannel?) {}
                    override fun onRenegotiationNeeded() {}
                }
            )

            peerConnection = pc
            pc?.addTrack(track, listOf("screen-stream"))
            val dc = pc?.createDataChannel("control", DataChannel.Init())
            dataChannel = dc
            val updateDcState: () -> Unit = {
                val state = dc?.state()
                val isOpen = state == DataChannel.State.OPEN
                DroidLinkRepository.addDebugLog("Host", "DataChannel state -> $state")
                if (isOpen) {
                    wasDataChannelOpen = true
                }
                DroidLinkRepository.updateHostState {
                    it.copy(
                        dataChannelOpen = isOpen,
                        phase = if (isOpen) HostConnectionPhase.CONNECTED else it.phase,
                        statusDetail = if (isOpen) {
                            "Control channel active ($roomId)"
                        } else {
                            it.statusDetail
                        }
                    )
                }
                if (!isOpen && wasDataChannelOpen &&
                    (state == DataChannel.State.CLOSED || state == DataChannel.State.CLOSING) &&
                    !isStopping && myGeneration == sessionGeneration
                ) {
                    serviceScope?.launch {
                        handleViewerDisconnected(myGeneration)
                    }
                }
            }
            dc?.registerObserver(object : DataChannel.Observer {
                override fun onBufferedAmountChange(prev: Long) {}

                override fun onStateChange() {
                    updateDcState()
                }

                override fun onMessage(buffer: DataChannel.Buffer) {
                    val bytes = ByteArray(buffer.data.remaining())
                    buffer.data.get(bytes)
                    val commandJson = String(bytes, Charsets.UTF_8)
                    DroidLinkRepository.addDebugLog("Host", "RX DC: $commandJson")
                    val cmdType = runCatching { JSONObject(commandJson).optString("type") }.getOrDefault("")
                    val accessibility = RemoteControlAccessibilityService.instance
                    val shizukuReady = ShizukuControlManager.isReady()

                    if (cmdType == "ping") {
                        val accSetting = DroidLinkRepository.isAccessibilityEnabledInSettings.value
                        val msg = "Pong! ShizukuReady=$shizukuReady, AccBound=${accessibility != null}, AccSetting=$accSetting"
                        DroidLinkRepository.recordRemoteCommand(msg)
                        sendHostStatusToViewer(
                            ok = shizukuReady || accessibility != null,
                            message = msg
                        )
                        return
                    }

                    if (cmdType == "text") {
                        when {
                            accessibility != null -> {
                                accessibility.handleCommand(commandJson) { ok, detail ->
                                    if (!ok) {
                                        DroidLinkRepository.recordRemoteCommand("Failed: $detail")
                                    }
                                    sendHostStatusToViewer(ok = ok, message = detail)
                                }
                            }

                            shizukuReady -> {
                                ShizukuControlManager.handleCommand(commandJson) { ok, detail ->
                                    if (!ok) {
                                        DroidLinkRepository.recordRemoteCommand("Failed: $detail")
                                    }
                                    sendHostStatusToViewer(ok = ok, message = detail)
                                }
                            }

                            else -> {
                                DroidLinkRepository.recordRemoteCommand("Ignored: No Control Service")
                                sendHostStatusToViewer(
                                    ok = false,
                                    message = "Enable Shizuku or Accessibility Service on Host phone"
                                )
                            }
                        }
                        return
                    }

                    when {
                        shizukuReady -> {
                            ShizukuControlManager.handleCommand(commandJson) { ok, detail ->
                                if (!ok) {
                                    DroidLinkRepository.recordRemoteCommand("Failed: $detail")
                                }
                                sendHostStatusToViewer(ok = ok, message = detail)
                            }
                        }

                        accessibility != null -> {
                            accessibility.handleCommand(commandJson) { ok, detail ->
                                if (!ok) {
                                    DroidLinkRepository.recordRemoteCommand("Failed: $detail")
                                }
                                sendHostStatusToViewer(ok = ok, message = detail)
                            }
                        }

                        else -> {
                            DroidLinkRepository.addDebugLog(
                                "Host",
                                "Rejected: Shizuku not bound and AccessibilityService.instance is null"
                            )
                            DroidLinkRepository.recordRemoteCommand("Ignored: Control Engine OFF")
                            sendHostStatusToViewer(
                                ok = false,
                                message = "Enable Shizuku Touch or Accessibility Service on Host phone"
                            )
                        }
                    }
                }
            })
            if (dc?.state() == DataChannel.State.OPEN) {
                updateDcState()
            }
        }
    }

    private fun addOrQueueRemoteCandidate(candidate: IceCandidate) {
        synchronized(pcLock) {
            val pc = peerConnection
            if (pc != null && remoteDescriptionSet) {
                val added = pc.addIceCandidate(candidate)
                if (!added) {
                    DroidLinkRepository.addDebugLog("Host", "addIceCandidate returned false")
                }
            } else {
                pendingRemoteCandidates.add(candidate)
            }
        }
    }

    private fun applyRemoteAnswer(sdpText: String) {
        val pc = synchronized(pcLock) { peerConnection } ?: return
        val sdp = SessionDescription(SessionDescription.Type.ANSWER, sdpText)
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    synchronized(pcLock) {
                        remoteDescriptionSet = true
                        val queued = pendingRemoteCandidates.toList()
                        pendingRemoteCandidates.clear()
                        for (c in queued) {
                            peerConnection?.addIceCandidate(c)
                        }
                        DroidLinkRepository.addDebugLog(
                            "Host",
                            "Answer applied; flushed ${queued.size} viewer ICE candidates"
                        )
                    }
                }

                override fun onSetFailure(err: String?) {
                    DroidLinkRepository.addDebugLog("Host", "setRemoteDescription(ANSWER) failed: $err")
                }
            },
            sdp
        )
    }

    private fun sendHostStatusToViewer(ok: Boolean, message: String) {
        val dc = dataChannel ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        val payload = JSONObject().apply {
            put("type", "host-status")
            put("ok", ok)
            put("message", message)
        }.toString()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val directBuffer = java.nio.ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            flip()
        }
        val sent = dc.send(DataChannel.Buffer(directBuffer, false))
        DroidLinkRepository.addDebugLog("Host", "TX host-status (sent=$sent, ok=$ok): $message")
    }

    private suspend fun handleViewerDisconnected(expectedGeneration: Long) {
        if (isStopping || expectedGeneration != sessionGeneration) return
        if (activeViewerUid.isEmpty() && !offerSentForViewer) return

        activeViewerUid = ""
        offerSentForViewer = false
        answerAppliedForViewer = false
        seenViewerCandidateIds.clear()
        pendingLocalCandidates.clear()

        resetPeerConnection()

        DroidLinkRepository.updateHostState {
            it.copy(
                phase = HostConnectionPhase.WAITING_FOR_VIEWER,
                peerConnected = false,
                dataChannelOpen = false,
                statusDetail = "Viewer disconnected. Waiting in room \"$roomId\"..."
            )
        }

        if (signalingMode == SignalingMode.FIREBASE_CLOUD && cloudRoomCreated) {
            firestoreRepo?.resetRoomForNextViewer(roomId, pin)
        }
    }

    private fun connectSignaling() {
        if (signalingMode == SignalingMode.FIREBASE_CLOUD) {
            connectFirebaseSignaling()
        } else {
            connectWebSocketSignaling()
        }
    }

    private fun connectFirebaseSignaling() {
        val db = FirebaseFirestore.getInstance(getString(R.string.firestore_database_id))
        val repo = FirestoreSignalingRepository(db)
        firestoreRepo = repo

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope

        signalingJob = scope.launch {
            val createResult = repo.createOrResetHostRoom(roomId, pin)
            createResult.onFailure { err ->
                DroidLinkRepository.updateHostState {
                    it.copy(
                        isRunning = false,
                        phase = HostConnectionPhase.ERROR,
                        signalingConnected = false,
                        statusDetail = "Cloud signaling failed",
                        errorMessage = err.localizedMessage ?: "Failed to create cloud room"
                    )
                }
                stopSelf()
                return@launch
            }

            val sanitizedRoomId = createResult.getOrNull() ?: roomId
            roomId = sanitizedRoomId
            cloudRoomCreated = true

            DroidLinkRepository.updateHostState {
                it.copy(
                    phase = HostConnectionPhase.WAITING_FOR_VIEWER,
                    roomId = sanitizedRoomId,
                    signalingConnected = true,
                    statusDetail = "Cloud room \"$sanitizedRoomId\" ready. Waiting for viewer..."
                )
            }

            // Collect remote ICE candidates from viewer
            launch {
                try {
                    repo.observeViewerCandidates(sanitizedRoomId).collect { candidates ->
                        val currentViewer = activeViewerUid
                        for (record in candidates) {
                            if (currentViewer.isNotEmpty() && record.viewerUid != currentViewer) {
                                continue
                            }
                            if (seenViewerCandidateIds.add(record.id)) {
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
                    Log.e(TAG, "Viewer candidate listener failed", e)
                }
            }

            // Observe room state transitions (viewer join, reconnect, & SDP answer)
            try {
                repo.observeRoomForHost(sanitizedRoomId).collect { room ->
                    if (room == null) return@collect

                    val isFreshJoinEvent = room.viewerUid.isNotEmpty() && room.status == "joining" &&
                        (room.viewerUid != activeViewerUid ||
                            room.updatedAt != lastHandledJoinAt ||
                            !offerSentForViewer)

                    if (isFreshJoinEvent) {
                        lastHandledJoinAt = room.updatedAt
                        val wasRejoin = offerSentForViewer || answerAppliedForViewer
                        activeViewerUid = room.viewerUid
                        offerSentForViewer = true
                        answerAppliedForViewer = false
                        if (room.answerSdp.isNotEmpty()) {
                            lastAppliedAnswerSdp = room.answerSdp
                        }
                        seenViewerCandidateIds.clear()
                        pendingLocalCandidates.clear()

                        if (wasRejoin) {
                            resetPeerConnection()
                        }
                        repo.clearHostCandidates(sanitizedRoomId)

                        DroidLinkRepository.updateHostState {
                            it.copy(
                                phase = HostConnectionPhase.NEGOTIATING,
                                statusDetail = "Viewer joined. Negotiating WebRTC..."
                            )
                        }
                        createAndSendOffer()
                    }

                    if (room.status == "answering" &&
                        room.answerSdp.isNotEmpty() &&
                        !answerAppliedForViewer &&
                        room.answerSdp != lastAppliedAnswerSdp
                    ) {
                        answerAppliedForViewer = true
                        lastAppliedAnswerSdp = room.answerSdp
                        DroidLinkRepository.addDebugLog("Host", "Applying Firebase viewer Answer SDP")
                        applyRemoteAnswer(room.answerSdp)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DroidLinkRepository.updateHostState {
                    it.copy(
                        isRunning = false,
                        phase = HostConnectionPhase.ERROR,
                        signalingConnected = false,
                        peerConnected = false,
                        dataChannelOpen = false,
                        statusDetail = "Cloud signaling disconnected",
                        errorMessage = e.localizedMessage ?: "Firestore room listener failed"
                    )
                }
                stopSelf()
            }
        }
    }

    private fun connectWebSocketSignaling() {
        val client = OkHttpClient()
        okHttpClient = client
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serviceScope = scope

        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (e: Exception) {
            DroidLinkRepository.updateHostState {
                it.copy(
                    isRunning = false,
                    phase = HostConnectionPhase.ERROR,
                    statusDetail = "Invalid signaling URL",
                    errorMessage = e.message ?: "Invalid WebSocket URL"
                )
            }
            stopSelf()
            return
        }

        ws = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(
                        JSONObject().apply {
                            put("type", "join")
                            put("roomId", roomId)
                            put("role", "host")
                            if (pin.isNotEmpty()) put("pin", pin)
                        }.toString()
                    )
                    DroidLinkRepository.updateHostState {
                        it.copy(
                            phase = HostConnectionPhase.WAITING_FOR_VIEWER,
                            signalingConnected = true,
                            statusDetail = "Waiting for viewer in room \"$roomId\"..."
                        )
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val msg = JSONObject(text)
                        when (msg.optString("type")) {
                            "auth-error" -> {
                                val err = msg.optString("message", "Invalid room PIN")
                                DroidLinkRepository.updateHostState {
                                    it.copy(
                                        isRunning = false,
                                        phase = HostConnectionPhase.ERROR,
                                        signalingConnected = false,
                                        statusDetail = err,
                                        errorMessage = err
                                    )
                                }
                                stopSelf()
                            }

                            "peer-joined" -> {
                                resetPeerConnection()
                                DroidLinkRepository.updateHostState {
                                    it.copy(
                                        phase = HostConnectionPhase.NEGOTIATING,
                                        statusDetail = "Viewer joined. Negotiating WebRTC..."
                                    )
                                }
                                createAndSendOffer()
                            }

                            "answer" -> {
                                DroidLinkRepository.addDebugLog("Host", "Applying WS viewer Answer SDP")
                                applyRemoteAnswer(msg.getString("sdp"))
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
                        Log.w(TAG, "Malformed signaling message", e)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    DroidLinkRepository.updateHostState {
                        it.copy(signalingConnected = false)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val errorMsg = buildWebSocketFailureMessage(t, response)
                    DroidLinkRepository.updateHostState {
                        it.copy(
                            isRunning = false,
                            phase = HostConnectionPhase.ERROR,
                            signalingConnected = false,
                            peerConnected = false,
                            dataChannelOpen = false,
                            statusDetail = "Signaling connection failed",
                            errorMessage = errorMsg
                        )
                    }
                    stopSelf()
                }
            }
        )
    }

    private fun buildWebSocketFailureMessage(t: Throwable, response: Response?): String {
        val raw = t.message ?: "Unable to reach signaling server"
        return when {
            response != null && raw.contains("Sec-WebSocket-Accept", ignoreCase = true) ->
                "Server returned HTTP ${response.code} instead of upgrading to WebSocket (Sec-WebSocket-Accept missing). Switch to Firebase Cloud or verify your custom wss:// server."
            response != null ->
                "HTTP ${response.code}: $raw"
            raw.contains("Sec-WebSocket-Accept", ignoreCase = true) ->
                "Server did not complete WebSocket handshake (missing Sec-WebSocket-Accept). Switch to Firebase Cloud or use an active wss:// signaling server."
            else -> raw
        }
    }

    private fun createAndSendOffer() {
        peerConnection?.createOffer(
            object : SimpleSdpObserver() {
                override fun onCreateSuccess(sdp: SessionDescription) {
                    DroidLinkRepository.addDebugLog(
                        "Host",
                        "Offer created (hasDataChannel=${sdp.description.contains("webrtc-datachannel")})"
                    )
                    peerConnection?.setLocalDescription(
                        object : SimpleSdpObserver() {
                            override fun onSetFailure(err: String?) {
                                DroidLinkRepository.addDebugLog("Host", "setLocalDescription(OFFER) failed: $err")
                            }
                        },
                        sdp
                    )
                    if (signalingMode == SignalingMode.FIREBASE_CLOUD) {
                        serviceScope?.launch {
                            firestoreRepo?.publishOffer(roomId, sdp.description)
                        }
                    } else {
                        ws?.send(
                            JSONObject().apply {
                                put("type", "offer")
                                put("sdp", sdp.description)
                            }.toString()
                        )
                    }
                }

                override fun onCreateFailure(err: String?) {
                    DroidLinkRepository.addDebugLog("Host", "createOffer failed: $err")
                }
            },
            MediaConstraints()
        )
    }

    private fun cleanupResources() {
        isStopping = true
        val shouldCloseCloudRoom = cloudRoomCreated && signalingMode == SignalingMode.FIREBASE_CLOUD
        val repoToClose = firestoreRepo
        val roomToClose = roomId

        cloudRoomCreated = false
        activeViewerUid = ""
        offerSentForViewer = false
        answerAppliedForViewer = false
        wasDataChannelOpen = false
        remoteDescriptionSet = false
        lastAppliedAnswerSdp = ""
        lastHandledJoinAt = null
        seenViewerCandidateIds.clear()
        pendingLocalCandidates.clear()
        synchronized(pcLock) {
            pendingRemoteCandidates.clear()
        }

        disconnectGraceJob?.cancel()
        disconnectGraceJob = null
        signalingJob?.cancel()
        signalingJob = null
        serviceScope?.cancel()
        serviceScope = null
        firestoreRepo = null

        if (shouldCloseCloudRoom && repoToClose != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                repoToClose.closeHostRoom(roomToClose)
            }
        }

        try {
            videoCapturer?.stopCapture()
        } catch (_: Exception) {
        }
        videoCapturer?.dispose()
        videoCapturer = null

        surfaceHelper?.dispose()
        surfaceHelper = null

        localVideoTrack?.dispose()
        localVideoTrack = null

        synchronized(pcLock) {
            dataChannel?.close()
            dataChannel?.dispose()
            dataChannel = null

            peerConnection?.close()
            peerConnection?.dispose()
            peerConnection = null
        }

        ws?.close(1000, "Service stopped")
        ws = null

        okHttpClient?.dispatcher?.executorService?.shutdown()
        okHttpClient = null

        factory?.dispose()
        factory = null

        eglBase?.release()
        eglBase = null
    }

    override fun onDestroy() {
        cleanupResources()
        val currentError = DroidLinkRepository.hostState.value.errorMessage
        if (currentError == null) {
            DroidLinkRepository.resetHostState()
        } else {
            DroidLinkRepository.updateHostState {
                it.copy(
                    isRunning = false,
                    isCapturingScreen = false,
                    signalingConnected = false,
                    peerConnected = false,
                    dataChannelOpen = false
                )
            }
        }
        super.onDestroy()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) {}
        override fun onSetFailure(err: String?) {}
    }
}
