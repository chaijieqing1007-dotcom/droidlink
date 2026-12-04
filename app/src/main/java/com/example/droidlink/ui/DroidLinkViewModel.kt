package com.example.droidlink.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import com.example.droidlink.data.DroidLinkDefaults
import com.example.droidlink.data.DroidLinkRepository
import com.example.droidlink.data.GlobalAction
import com.example.droidlink.data.HostServiceState
import com.example.droidlink.data.SignalingMode
import com.example.droidlink.data.ViewerSessionState
import com.example.droidlink.service.RemoteControlAccessibilityService
import com.example.droidlink.shizuku.ShizukuControlManager
import com.example.droidlink.shizuku.ShizukuStatus
import com.example.droidlink.webrtc.ViewerSessionManager
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.EglBase
import org.webrtc.VideoTrack

class DroidLinkViewModel(
    application: Application,
    firestore: FirebaseFirestore
) : AndroidViewModel(application) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val viewerManager = ViewerSessionManager(application.applicationContext, firestore)

    init {
        ShizukuControlManager.init(application.applicationContext)
    }

    private val _signalingMode = MutableStateFlow(SignalingMode.FIREBASE_CLOUD)
    val signalingMode: StateFlow<SignalingMode> = _signalingMode.asStateFlow()

    private val _wsUrl = MutableStateFlow(DroidLinkDefaults.DEFAULT_WS_URL)
    val wsUrl: StateFlow<String> = _wsUrl.asStateFlow()

    private val _roomId = MutableStateFlow(DroidLinkDefaults.DEFAULT_ROOM_ID)
    val roomId: StateFlow<String> = _roomId.asStateFlow()

    private val _pin = MutableStateFlow("")
    val pin: StateFlow<String> = _pin.asStateFlow()

    val isAccessibilityEnabled: StateFlow<Boolean> = DroidLinkRepository.isAccessibilityEnabled
    val isAccessibilityEnabledInSettings: StateFlow<Boolean> =
        DroidLinkRepository.isAccessibilityEnabledInSettings
    private val _isOverlayPermissionGranted = MutableStateFlow(false)
    val isOverlayPermissionGranted: StateFlow<Boolean> = _isOverlayPermissionGranted.asStateFlow()
    private val _isBatteryOptimizationIgnored = MutableStateFlow(false)
    val isBatteryOptimizationIgnored: StateFlow<Boolean> = _isBatteryOptimizationIgnored.asStateFlow()
    val shizukuStatus: StateFlow<ShizukuStatus> = ShizukuControlManager.status
    val hostState: StateFlow<HostServiceState> = DroidLinkRepository.hostState
    val viewerState: StateFlow<ViewerSessionState> = viewerManager.state
    val remoteVideoTrack: StateFlow<VideoTrack?> = viewerManager.remoteVideoTrack
    val debugLogs: StateFlow<List<String>> = DroidLinkRepository.debugLogs
    val nodeClickCompatMode: StateFlow<Boolean> = DroidLinkRepository.nodeClickCompatMode

    val viewerEglContext: EglBase.Context?
        get() = viewerManager.eglContext

    fun updateSignalingMode(mode: SignalingMode) {
        _signalingMode.value = mode
    }

    fun updateWsUrl(value: String) {
        _wsUrl.value = value
    }

    fun updateRoomId(value: String) {
        _roomId.value = value
    }

    fun updatePin(value: String) {
        _pin.value = value
    }

    fun refreshAccessibilityStatus(context: Context) {
        val enabledByInstance = RemoteControlAccessibilityService.instance != null
        val enabledInSettings = isAccessibilityServiceEnabledInSettings(context)
        DroidLinkRepository.setAccessibilityEnabled(enabledByInstance)
        DroidLinkRepository.setAccessibilityEnabledInSettings(enabledInSettings)
        if (!enabledByInstance && enabledInSettings) {
            DroidLinkRepository.updateHostState {
                if (it.isRunning && it.lastCommandLabel == null) {
                    it.copy(lastCommandLabel = "Re-toggle Accessibility Service in Settings")
                } else {
                    it
                }
            }
        }
    }

    private fun isAccessibilityServiceEnabledInSettings(context: Context): Boolean {
        val expectedComponent = ComponentName(context, RemoteControlAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentName = ComponentName.unflattenFromString(splitter.next())
            if (componentName == expectedComponent) {
                return true
            }
        }
        return false
    }

    fun connectViewer() {
        viewerManager.connect(_signalingMode.value, _wsUrl.value, _roomId.value, _pin.value)
    }

    fun disconnectViewer() {
        viewerManager.disconnect()
    }

    fun sendTap(x: Float, y: Float, durationMs: Long = 80L) {
        viewerManager.sendTap(x, y, durationMs)
    }

    fun sendSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        viewerManager.sendSwipe(x1, y1, x2, y2, durationMs)
    }

    fun sendGlobalAction(action: GlobalAction) {
        viewerManager.sendGlobal(action)
    }

    fun sendRemoteText(text: String) {
        viewerManager.sendText(text)
    }

    fun sendPing() {
        viewerManager.sendPing()
    }

    fun clearDebugLogs() {
        DroidLinkRepository.clearDebugLogs()
    }

    fun setNodeClickCompatMode(enabled: Boolean) {
        DroidLinkRepository.setNodeClickCompatMode(enabled)
    }

    fun runAccessibilitySelfTest(
        targetScreenX: Float,
        targetScreenY: Float,
        onResult: (Boolean, String) -> Unit
    ) {
        val service = RemoteControlAccessibilityService.instance
        if (service == null) {
            DroidLinkRepository.addDebugLog("Accessibility", "Self-test skipped: service instance is null")
            onResult(false, "Accessibility Service not bound")
            return
        }
        service.performSelfTestTap(targetScreenX, targetScreenY, onResult)
    }

    fun runAccessibilitySelfTestNodeClick(
        targetScreenX: Float,
        targetScreenY: Float,
        onResult: (Boolean, String) -> Unit
    ) {
        val service = RemoteControlAccessibilityService.instance
        if (service == null) {
            onResult(false, "Accessibility Service not bound")
            return
        }
        service.performSelfTestNodeClick(targetScreenX, targetScreenY, onResult)
    }

    fun refreshShizukuStatus() {
        ShizukuControlManager.refreshState()
    }

    fun refreshOverlayPermission(context: Context) {
        val granted = Settings.canDrawOverlays(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        if (_isOverlayPermissionGranted.value != granted || _isBatteryOptimizationIgnored.value != batteryIgnored) {
            DroidLinkRepository.addDebugLog(
                "Overlay",
                "canDrawOverlays=$granted, batteryOptimizationIgnored=$batteryIgnored"
            )
        }
        _isOverlayPermissionGranted.value = granted
        _isBatteryOptimizationIgnored.value = batteryIgnored
    }

    fun requestShizukuPermission() {
        ShizukuControlManager.requestPermissionOrBind()
    }

    fun rebindShizuku() {
        ShizukuControlManager.rebindUserService()
    }

    fun openShizukuApp(context: Context) {
        ShizukuControlManager.openShizukuOrInstall(context)
    }

    fun runShizukuSelfTest(
        targetScreenX: Float,
        targetScreenY: Float,
        onResult: (Boolean, String) -> Unit
    ) {
        ShizukuControlManager.performSelfTestTap(targetScreenX, targetScreenY) { ok, detail ->
            mainHandler.post {
                onResult(ok, detail)
            }
        }
    }

    fun updateRemoteVideoDimensions(width: Int, height: Int) {
        viewerManager.updateVideoDimensions(width, height)
    }

    override fun onCleared() {
        viewerManager.destroy()
        super.onCleared()
    }
}
