package com.example.droidlink.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import com.example.droidlink.IShizukuControlService
import com.example.droidlink.data.DroidLinkRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ShizukuStatus(
    val installed: Boolean = false,
    val binderRunning: Boolean = false,
    val permissionGranted: Boolean = false,
    val serviceBound: Boolean = false,
    val version: Int = -1,
    val lastError: String? = null
) {
    val isReady: Boolean
        get() = binderRunning && permissionGranted && serviceBound
}

object ShizukuControlManager {
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE_SHIZUKU = 1001
    private const val SERVICE_SUFFIX = "shizuku_input"
    private const val SERVICE_VERSION = 1

    private val initialized = AtomicBoolean(false)
    private val inputExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var controlService: IShizukuControlService? = null

    @Volatile
    private var bindingInFlight = false

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        DroidLinkRepository.addDebugLog("Shizuku", "Binder received")
        refreshState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        controlService = null
        bindingInFlight = false
        DroidLinkRepository.addDebugLog("Shizuku", "Binder dead")
        _status.update {
            it.copy(
                binderRunning = false,
                serviceBound = false
            )
        }
        refreshState()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU) {
                val granted = grantResult == PackageManager.PERMISSION_GRANTED
                DroidLinkRepository.addDebugLog("Shizuku", "Permission result -> granted=$granted")
                _status.update {
                    it.copy(
                        permissionGranted = granted,
                        lastError = if (granted) null else "Shizuku permission denied"
                    )
                }
                if (granted) {
                    bindUserService()
                }
            }
        }

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingInFlight = false
            if (binder != null && binder.pingBinder()) {
                controlService = IShizukuControlService.Stub.asInterface(binder)
                DroidLinkRepository.addDebugLog("Shizuku", "UserService bound (uid=2000 touch ready)")
                _status.update {
                    it.copy(
                        serviceBound = true,
                        lastError = null
                    )
                }
            } else {
                controlService = null
                _status.update {
                    it.copy(
                        serviceBound = false,
                        lastError = "Shizuku binder not alive"
                    )
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingInFlight = false
            controlService = null
            DroidLinkRepository.addDebugLog("Shizuku", "UserService disconnected")
            _status.update {
                it.copy(serviceBound = false)
            }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (initialized.compareAndSet(false, true)) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshState()
    }

    fun isReady(): Boolean {
        val svc = controlService ?: return false
        return runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)
    }

    fun refreshState() {
        val ctx = appContext ?: return
        val installed = isPackageInstalled(ctx, SHIZUKU_PACKAGE)
        val binderRunning = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val version = if (binderRunning) {
            runCatching { Shizuku.getVersion() }.getOrDefault(-1)
        } else {
            -1
        }
        val permissionGranted = if (binderRunning) {
            runCatching {
                !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else {
            false
        }
        val bound = isReady()

        _status.update {
            it.copy(
                installed = installed,
                binderRunning = binderRunning,
                permissionGranted = permissionGranted,
                serviceBound = bound,
                version = version,
                lastError = if (!binderRunning && it.serviceBound) null else it.lastError
            )
        }

        if (binderRunning && permissionGranted && !bound) {
            bindUserService()
        }
    }

    fun requestPermissionOrBind() {
        refreshState()
        val current = _status.value
        if (!current.binderRunning) {
            DroidLinkRepository.addDebugLog("Shizuku", "Cannot authorize: Shizuku service not running")
            _status.update { it.copy(lastError = "Start Shizuku first via Wireless Debugging") }
            return
        }
        if (current.permissionGranted) {
            bindUserService()
            return
        }
        runCatching {
            if (Shizuku.isPreV11()) {
                _status.update { it.copy(lastError = "Shizuku version too old (pre-v11)") }
                return
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                DroidLinkRepository.addDebugLog("Shizuku", "Permission rationale required; requesting anyway")
            }
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        }.onFailure { err ->
            DroidLinkRepository.addDebugLog("Shizuku", "requestPermission failed: ${err.message}")
            _status.update { it.copy(lastError = err.message ?: "Failed to request permission") }
        }
    }

    fun bindUserService() {
        val ctx = appContext ?: return
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return
        if (isReady()) {
            _status.update { it.copy(serviceBound = true, lastError = null) }
            return
        }
        if (bindingInFlight) return
        bindingInFlight = true

        val args = buildUserServiceArgs(ctx) ?: run {
            bindingInFlight = false
            return
        }

        runCatching {
            Shizuku.bindUserService(args, userServiceConnection)
            DroidLinkRepository.addDebugLog("Shizuku", "Binding UserService...")
        }.onFailure { err ->
            bindingInFlight = false
            DroidLinkRepository.addDebugLog("Shizuku", "bindUserService error: ${err.message}")
            _status.update { it.copy(lastError = err.message ?: "Failed to bind Shizuku service") }
        }
    }

    fun rebindUserService() {
        val ctx = appContext ?: return
        bindingInFlight = false
        controlService = null
        val args = buildUserServiceArgs(ctx)
        if (args != null) {
            runCatching { Shizuku.unbindUserService(args, userServiceConnection, true) }
        }
        refreshState()
        bindUserService()
    }

    fun openShizukuOrInstall(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        } else {
            val marketIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://shizuku.rikka.app/download/")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(marketIntent) }
        }
    }

    fun performSelfTestTap(
        screenX: Float,
        screenY: Float,
        onResult: (ok: Boolean, detail: String) -> Unit
    ) {
        val svc = controlService
        if (svc == null || !isReady()) {
            onResult(false, "Shizuku UserService not bound")
            return
        }
        inputExecutor.execute {
            val ok = runCatching { svc.tap(screenX, screenY, 90L) }
                .onFailure {
                    DroidLinkRepository.addDebugLog("Shizuku", "Self-test tap error: ${it.message}")
                    handleServiceFailureIfDead()
                }
                .getOrDefault(false)
            val detail = if (ok) {
                "Shizuku tap (${screenX.toInt()}, ${screenY.toInt()})"
            } else {
                "Shizuku tap failed at (${screenX.toInt()}, ${screenY.toInt()})"
            }
            DroidLinkRepository.addDebugLog("Shizuku", "$detail -> ok=$ok")
            if (ok) {
                DroidLinkRepository.recordRemoteCommand(detail)
            }
            onResult(ok, detail)
        }
    }

    fun handleCommand(
        jsonStr: String,
        onResult: (ok: Boolean, detail: String) -> Unit
    ) {
        val svc = controlService
        if (svc == null || !isReady()) {
            onResult(false, "Shizuku UserService not bound")
            return
        }

        inputExecutor.execute {
            try {
                val json = JSONObject(jsonStr)
                val (w, h) = getScreenSize()
                val maxX = (w - 2).coerceAtLeast(1).toFloat()
                val maxY = (h - 2).coerceAtLeast(1).toFloat()

                when (json.optString("type")) {
                    "tap" -> {
                        val x = (json.getDouble("x").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                        val y = (json.getDouble("y").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                        val duration = json.optLong("duration", 90L).coerceIn(40L, 2000L)
                        val ok = svc.tap(x, y, duration)
                        val label = if (duration >= 300L) {
                            "Long press (${x.toInt()}, ${y.toInt()}) [Shizuku]"
                        } else {
                            "Tap (${x.toInt()}, ${y.toInt()}) [Shizuku]"
                        }
                        DroidLinkRepository.addDebugLog("Shizuku", "$label -> ok=$ok")
                        if (ok) DroidLinkRepository.recordRemoteCommand(label)
                        onResult(ok, if (ok) label else "Shizuku tap injection failed")
                    }

                    "swipe" -> {
                        val x1 = (json.getDouble("x1").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                        val y1 = (json.getDouble("y1").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                        val x2 = (json.getDouble("x2").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                        val y2 = (json.getDouble("y2").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                        val duration = json.optLong("duration", 250L).coerceIn(60L, 2500L)
                        val ok = svc.swipe(x1, y1, x2, y2, duration)
                        val label = "Swipe (${duration}ms) [Shizuku]"
                        DroidLinkRepository.addDebugLog("Shizuku", "$label -> ok=$ok")
                        if (ok) DroidLinkRepository.recordRemoteCommand(label)
                        onResult(ok, if (ok) label else "Shizuku swipe injection failed")
                    }

                    "global" -> {
                        val action = json.optString("action")
                        val ok = when (action) {
                            "back" -> svc.keyEvent(KeyEvent.KEYCODE_BACK)
                            "home" -> svc.keyEvent(KeyEvent.KEYCODE_HOME)
                            "recents" -> svc.keyEvent(KeyEvent.KEYCODE_APP_SWITCH)
                            "notifications" -> svc.expandNotifications()
                            else -> false
                        }
                        val label = "Action: $action [Shizuku]"
                        DroidLinkRepository.addDebugLog("Shizuku", "$label -> ok=$ok")
                        if (ok) DroidLinkRepository.recordRemoteCommand(label)
                        onResult(ok, if (ok) label else "Shizuku action '$action' failed")
                    }

                    "text" -> {
                        val text = json.optString("text", "")
                        if (text.isEmpty()) {
                            onResult(false, "Empty text payload")
                            return@execute
                        }
                        val isAscii = text.all { it.code in 32..126 }
                        if (!isAscii) {
                            onResult(false, "Enable Accessibility Service on Host for Unicode/Chinese text")
                            return@execute
                        }
                        val ok = svc.inputAsciiText(text)
                        val label = "Text input [Shizuku]"
                        if (ok) DroidLinkRepository.recordRemoteCommand(label)
                        onResult(ok, if (ok) label else "Shizuku text input failed")
                    }

                    else -> onResult(false, "Unsupported command type")
                }
            } catch (e: Exception) {
                DroidLinkRepository.addDebugLog("Shizuku", "Command exception: ${e.message}")
                handleServiceFailureIfDead()
                onResult(false, e.message ?: "Shizuku execution error")
            }
        }
    }

    private fun handleServiceFailureIfDead() {
        if (!isReady()) {
            controlService = null
            _status.update { it.copy(serviceBound = false) }
            refreshState()
        }
    }

    private fun buildUserServiceArgs(ctx: Context): Shizuku.UserServiceArgs? {
        return runCatching {
            Shizuku.UserServiceArgs(
                ComponentName(ctx.packageName, ShizukuShellService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix(SERVICE_SUFFIX)
                .debuggable(false)
                .version(SERVICE_VERSION)
        }.getOrNull()
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        val ctx = appContext ?: return 1080 to 2400
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = ctx.getSystemService(WindowManager::class.java)
                val bounds = wm.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            }
        }
        val displayManager = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display?.getRealMetrics(metrics)
        val w = metrics.widthPixels.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels
        val h = metrics.heightPixels.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels
        return w to h
    }
}
