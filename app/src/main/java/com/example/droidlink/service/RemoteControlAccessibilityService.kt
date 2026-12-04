package com.example.droidlink.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.droidlink.data.DroidLinkRepository
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DroidLinkAccessibility"
        private const val GESTURE_START_DELAY_MS = 0L
        private const val GESTURE_WATCHDOG_MS = 700L

        var instance: RemoteControlAccessibilityService? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DroidLinkRepository.setAccessibilityEnabled(true)
        val (w, h) = getScreenSize()
        val canGestures = serviceInfo?.let {
            (it.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
        }
        DroidLinkRepository.addDebugLog(
            "Accessibility",
            "Connected (${Build.MANUFACTURER} ${Build.MODEL} API ${Build.VERSION.SDK_INT}, ${w}x${h}, canGestures=$canGestures)"
        )
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
            DroidLinkRepository.setAccessibilityEnabled(false)
            DroidLinkRepository.addDebugLog("Accessibility", "Service unbound by system")
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            DroidLinkRepository.setAccessibilityEnabled(false)
            DroidLinkRepository.addDebugLog("Accessibility", "Service destroyed")
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun handleCommand(
        jsonStr: String,
        onResult: ((ok: Boolean, detail: String) -> Unit)? = null
    ) {
        mainHandler.post {
            executeCommandOnMainThread(jsonStr, onResult)
        }
    }

    fun performSelfTestTap(
        screenX: Float,
        screenY: Float,
        onResult: (ok: Boolean, detail: String) -> Unit
    ) {
        mainHandler.post {
            val (w, h) = getScreenSize()
            val maxX = (w - 1).coerceAtLeast(0)
            val maxY = (h - 1).coerceAtLeast(0)
            val ix = screenX.toInt().coerceIn(0, maxX)
            val iy = screenY.toInt().coerceIn(0, maxY)
            val tapPath = Path().apply {
                moveTo(ix.toFloat(), iy.toFloat())
            }
            DroidLinkRepository.addDebugLog(
                "Accessibility",
                "Self-test OS tap at ($ix, $iy) on ${w}x${h} [${environmentFlagsSummary()}]"
            )
            performGesture(
                path = tapPath,
                durationMs = 50L,
                label = "Self-Test Tap ($ix, $iy)",
                fallbackTapPoint = null,
                onResult = onResult
            )
        }
    }

    fun performSelfTestNodeClick(
        screenX: Float,
        screenY: Float,
        onResult: (ok: Boolean, detail: String) -> Unit
    ) {
        mainHandler.post {
            val clicked = performNodeClickAt(screenX.toInt(), screenY.toInt(), longClick = false)
            if (clicked) {
                DroidLinkRepository.recordRemoteCommand("Self-Test NodeClick (${screenX.toInt()}, ${screenY.toInt()})")
                onResult(true, "NodeClick succeeded at (${screenX.toInt()}, ${screenY.toInt()})")
            } else {
                onResult(false, "No clickable node found at (${screenX.toInt()}, ${screenY.toInt()})")
            }
        }
    }

    private fun executeCommandOnMainThread(
        jsonStr: String,
        onResult: ((ok: Boolean, detail: String) -> Unit)?
    ) {
        try {
            val json = JSONObject(jsonStr)
            val (w, h) = getScreenSize()
            val maxX = (w - 1).coerceAtLeast(0)
            val maxY = (h - 1).coerceAtLeast(0)
            val useNodeCompat = DroidLinkRepository.nodeClickCompatMode.value

            when (json.optString("type")) {
                "tap" -> {
                    val ix = (json.getDouble("x").coerceIn(0.0, 1.0) * w).toInt().coerceIn(0, maxX)
                    val iy = (json.getDouble("y").coerceIn(0.0, 1.0) * h).toInt().coerceIn(0, maxY)
                    val duration = json.optLong("duration", 50L).coerceIn(50L, 2000L)
                    val isLong = duration >= 300L
                    val label = if (isLong) {
                        "Long press ($ix, $iy)"
                    } else {
                        "Tap ($ix, $iy)"
                    }

                    if (useNodeCompat && performNodeClickAt(ix, iy, longClick = isLong)) {
                        val compatLabel = "$label [Node]"
                        DroidLinkRepository.recordRemoteCommand(compatLabel)
                        onResult?.invoke(true, compatLabel)
                        return
                    }

                    val tapPath = Path().apply {
                        moveTo(ix.toFloat(), iy.toFloat())
                    }
                    DroidLinkRepository.addDebugLog(
                        "Accessibility",
                        "Dispatching $label dur=${duration}ms on ${w}x${h} [${environmentFlagsSummary()}]"
                    )
                    performGesture(
                        path = tapPath,
                        durationMs = duration,
                        label = label,
                        fallbackTapPoint = ix to iy,
                        onResult = onResult
                    )
                }

                "swipe" -> {
                    val ix1 = (json.getDouble("x1").coerceIn(0.0, 1.0) * w).toInt().coerceIn(0, maxX)
                    val iy1 = (json.getDouble("y1").coerceIn(0.0, 1.0) * h).toInt().coerceIn(0, maxY)
                    val ix2 = (json.getDouble("x2").coerceIn(0.0, 1.0) * w).toInt().coerceIn(0, maxX)
                    val iy2 = (json.getDouble("y2").coerceIn(0.0, 1.0) * h).toInt().coerceIn(0, maxY)
                    val duration = json.optLong("duration", 250L).coerceIn(50L, 2000L)

                    if (useNodeCompat && performNodeScroll(ix1.toFloat(), iy1.toFloat(), ix2.toFloat(), iy2.toFloat())) {
                        val scrollLabel = "Scroll [Node]"
                        DroidLinkRepository.recordRemoteCommand(scrollLabel)
                        onResult?.invoke(true, scrollLabel)
                        return
                    }

                    val path = Path().apply {
                        moveTo(ix1.toFloat(), iy1.toFloat())
                        if (ix1 != ix2 || iy1 != iy2) {
                            lineTo(ix2.toFloat(), iy2.toFloat())
                        }
                    }
                    performGesture(
                        path = path,
                        durationMs = duration,
                        label = "Swipe (${duration}ms)",
                        fallbackTapPoint = null,
                        onResult = onResult
                    )
                }

                "global" -> {
                    val action = json.optString("action")
                    val performed = when (action) {
                        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                        else -> false
                    }
                    DroidLinkRepository.addDebugLog("Accessibility", "Global '$action' -> $performed")
                    if (performed) {
                        val label = "Action: $action"
                        DroidLinkRepository.recordRemoteCommand(label)
                        onResult?.invoke(true, label)
                    } else {
                        onResult?.invoke(false, "Global action '$action' not supported or rejected")
                    }
                }

                "text" -> {
                    val text = json.optString("text", "")
                    if (text.isNotEmpty()) {
                        val applied = applyTextToFocusedInput(text)
                        if (applied) {
                            DroidLinkRepository.recordRemoteCommand("Text input")
                            onResult?.invoke(true, "Text entered")
                        } else {
                            onResult?.invoke(false, "No focused editable text field on Host")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to handle remote command: $jsonStr", e)
            onResult?.invoke(false, e.localizedMessage ?: "Gesture error")
        }
    }

    private fun performNodeClickAt(x: Int, y: Int, longClick: Boolean): Boolean {
        val actionId = if (longClick) {
            AccessibilityNodeInfo.ACTION_LONG_CLICK
        } else {
            AccessibilityNodeInfo.ACTION_CLICK
        }
        val candidate = findBestNodeAt(x, y) { node ->
            val supportsAction = node.actionList.any { it.id == actionId }
            val flagMatch = if (longClick) node.isLongClickable else node.isClickable
            node.isEnabled && (flagMatch || supportsAction)
        }
        if (candidate == null) {
            DroidLinkRepository.addDebugLog("Accessibility", "NodeClick miss at ($x, $y)")
            return false
        }
        val bounds = Rect()
        candidate.getBoundsInScreen(bounds)
        val ok = candidate.performAction(actionId)
        DroidLinkRepository.addDebugLog(
            "Accessibility",
            "NodeClick ${candidate.className} $bounds -> ok=$ok"
        )
        return ok
    }

    private fun performNodeScroll(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val dx = x2 - x1
        val dy = y2 - y1
        // Swiping finger UP (dy < 0) or LEFT (dx < 0) scrolls content FORWARD
        val scrollForward = if (abs(dy) >= abs(dx)) dy < 0 else dx < 0
        val actionId = if (scrollForward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val node = findBestNodeAt(x1.toInt(), y1.toInt()) { n ->
            n.isEnabled && (n.isScrollable || n.actionList.any { it.id == actionId })
        } ?: return false
        val ok = node.performAction(actionId)
        DroidLinkRepository.addDebugLog(
            "Accessibility",
            "NodeScroll ${if (scrollForward) "FWD" else "BACK"} ${node.className} -> ok=$ok"
        )
        return ok
    }

    private fun findBestNodeAt(
        x: Int,
        y: Int,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            windows
                .sortedByDescending { it.layer }
                .mapNotNullTo(roots) { it.root }
        }
        if (roots.isEmpty()) {
            rootInActiveWindow?.let { roots.add(it) }
        }

        val matches = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        val rect = Rect()
        for (root in roots) {
            collectMatchingNodes(root, x, y, rect, predicate, matches)
        }
        if (matches.isEmpty()) {
            rootInActiveWindow?.let { activeRoot ->
                collectMatchingNodes(activeRoot, x, y, rect, predicate, matches)
            }
        }
        return matches.minByOrNull { it.second }?.first
    }

    private fun collectMatchingNodes(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        scratchRect: Rect,
        predicate: (AccessibilityNodeInfo) -> Boolean,
        out: MutableList<Pair<AccessibilityNodeInfo, Int>>
    ) {
        if (node.isVisibleToUser) {
            node.getBoundsInScreen(scratchRect)
            if (scratchRect.contains(x, y) && predicate(node)) {
                val area = (scratchRect.width().coerceAtLeast(1)) * (scratchRect.height().coerceAtLeast(1))
                out.add(node to area)
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectMatchingNodes(child, x, y, scratchRect, predicate, out)
        }
    }

    private fun applyTextToFocusedInput(text: String): Boolean {
        val targetNode = findTargetInputNode() ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        // Fallback via clipboard paste for apps/WebViews that ignore ACTION_SET_TEXT
        return runCatching {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("DroidLink", text))
            targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private fun findTargetInputNode(): AccessibilityNodeInfo? {
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }

        for (window in windows) {
            val root = window.root ?: continue
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
            findEditableFocusedRecursive(root)?.let { return it }
        }
        return rootInActiveWindow?.let { findEditableFocusedRecursive(it) }
    }

    private fun findEditableFocusedRecursive(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findEditableFocusedRecursive(child)
            if (match != null) return match
        }
        return null
    }

    private fun performGesture(
        path: Path,
        durationMs: Long,
        label: String,
        fallbackTapPoint: Pair<Int, Int>?,
        onResult: ((ok: Boolean, detail: String) -> Unit)?
    ) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, GESTURE_START_DELAY_MS, durationMs))
            .build()

        val startMs = SystemClock.uptimeMillis()
        val callbackHandled = AtomicBoolean(false)

        val watchdogRunnable = Runnable {
            if (!callbackHandled.compareAndSet(false, true)) return@Runnable
            val waited = SystemClock.uptimeMillis() - startMs
            DroidLinkRepository.addDebugLog(
                "Accessibility",
                "TIMEOUT (${waited}ms): no onCompleted/onCancelled for $label"
            )
            if (fallbackTapPoint != null &&
                performNodeClickAt(fallbackTapPoint.first, fallbackTapPoint.second, durationMs >= 300L)
            ) {
                val msg = "$label [Node]"
                DroidLinkRepository.recordRemoteCommand(msg)
                onResult?.invoke(true, msg)
            } else {
                onResult?.invoke(false, "Gesture stalled in OS (no callback after ${waited}ms)")
            }
        }

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    mainHandler.removeCallbacks(watchdogRunnable)
                    if (!callbackHandled.compareAndSet(false, true)) return
                    val elapsed = SystemClock.uptimeMillis() - startMs
                    DroidLinkRepository.addDebugLog(
                        "Accessibility",
                        "Gesture onCompleted (${elapsed}ms): $label"
                    )
                    DroidLinkRepository.recordRemoteCommand(label)
                    onResult?.invoke(true, label)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    mainHandler.removeCallbacks(watchdogRunnable)
                    if (!callbackHandled.compareAndSet(false, true)) return
                    val elapsed = SystemClock.uptimeMillis() - startMs
                    Log.w(TAG, "Gesture cancelled by system: $label")
                    DroidLinkRepository.addDebugLog(
                        "Accessibility",
                        "Gesture onCancelled (${elapsed}ms): $label"
                    )
                    if (fallbackTapPoint != null &&
                        performNodeClickAt(fallbackTapPoint.first, fallbackTapPoint.second, durationMs >= 300L)
                    ) {
                        val msg = "$label [Node]"
                        DroidLinkRepository.recordRemoteCommand(msg)
                        onResult?.invoke(true, msg)
                    } else {
                        onResult?.invoke(false, "Gesture cancelled by system")
                    }
                }
            },
            mainHandler
        )

        DroidLinkRepository.addDebugLog("Accessibility", "dispatchGesture accepted=$accepted ($label)")
        if (accepted) {
            mainHandler.postDelayed(watchdogRunnable, GESTURE_START_DELAY_MS + durationMs + GESTURE_WATCHDOG_MS)
        } else {
            callbackHandled.set(true)
            Log.w(TAG, "dispatchGesture returned false for: $label")
            if (fallbackTapPoint != null &&
                performNodeClickAt(fallbackTapPoint.first, fallbackTapPoint.second, durationMs >= 300L)
            ) {
                val msg = "$label [Node]"
                DroidLinkRepository.recordRemoteCommand(msg)
                onResult?.invoke(true, msg)
            } else {
                onResult?.invoke(false, "dispatchGesture rejected ($label)")
            }
        }
    }

    private fun getScreenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = getSystemService(WindowManager::class.java)
                val bounds = wm.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            }
        }
        val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        display?.getRealMetrics(metrics)
        val w = metrics.widthPixels.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = metrics.heightPixels.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        return w to h
    }

    private fun environmentFlagsSummary(): String {
        val overlay = Settings.canDrawOverlays(this)
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = pm?.isIgnoringBatteryOptimizations(packageName) ?: false
        val hostRunning = DroidLinkRepository.hostState.value.isRunning
        return "overlay=$overlay, batteryIgnored=$batteryIgnored, hostRunning=$hostRunning"
    }
}
