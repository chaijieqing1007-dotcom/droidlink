package com.example.droidlink.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.droidlink.data.DroidLinkRepository
import org.json.JSONObject
import kotlin.math.hypot

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DroidLinkAccessibility"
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
            (it.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
        }
        DroidLinkRepository.addDebugLog(
            "Accessibility",
            "Service connected (screen=${w}x${h}, canPerformGestures=$canGestures)"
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
            val maxX = (w - 2).coerceAtLeast(1).toFloat()
            val maxY = (h - 2).coerceAtLeast(1).toFloat()
            val x = screenX.coerceIn(1f, maxX)
            val y = screenY.coerceIn(1f, maxY)
            val tapPath = Path().apply {
                moveTo(x, y)
                lineTo((x + 1f).coerceAtMost(maxX), (y + 1f).coerceAtMost(maxY))
            }
            DroidLinkRepository.addDebugLog(
                "Accessibility",
                "Self-test tap at (${x.toInt()}, ${y.toInt()}) on ${w}x${h}"
            )
            performGesture(tapPath, 100L, "Self-Test Tap (${x.toInt()}, ${y.toInt()})", onResult)
        }
    }

    private fun executeCommandOnMainThread(
        jsonStr: String,
        onResult: ((ok: Boolean, detail: String) -> Unit)?
    ) {
        try {
            val json = JSONObject(jsonStr)
            val (w, h) = getScreenSize()
            val maxX = (w - 2).coerceAtLeast(1).toFloat()
            val maxY = (h - 2).coerceAtLeast(1).toFloat()

            when (json.optString("type")) {
                "tap" -> {
                    val x = (json.getDouble("x").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                    val y = (json.getDouble("y").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                    val duration = json.optLong("duration", 100L).coerceIn(60L, 2000L)
                    val label = if (duration >= 300L) {
                        "Long press (${x.toInt()}, ${y.toInt()})"
                    } else {
                        "Tap (${x.toInt()}, ${y.toInt()})"
                    }
                    // Add a 1px sub-slop move so OEM touch dispatchers always emit DOWN -> MOVE -> UP.
                    val tapPath = Path().apply {
                        moveTo(x, y)
                        lineTo((x + 1f).coerceAtMost(maxX), (y + 1f).coerceAtMost(maxY))
                    }
                    DroidLinkRepository.addDebugLog(
                        "Accessibility",
                        "Dispatching $label dur=${duration}ms on ${w}x${h}"
                    )
                    performGesture(tapPath, duration, label, onResult)
                }

                "swipe" -> {
                    val x1 = (json.getDouble("x1").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                    val y1 = (json.getDouble("y1").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                    val x2 = (json.getDouble("x2").coerceIn(0.0, 1.0) * w).toFloat().coerceIn(1f, maxX)
                    val y2 = (json.getDouble("y2").coerceIn(0.0, 1.0) * h).toFloat().coerceIn(1f, maxY)
                    val duration = json.optLong("duration", 250L).coerceIn(50L, 2000L)
                    val path = Path().apply {
                        moveTo(x1, y1)
                        if (hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()) >= 1.0) {
                            lineTo(x2, y2)
                        }
                    }
                    performGesture(path, duration, "Swipe (${duration}ms)", onResult)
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
        onResult: ((ok: Boolean, detail: String) -> Unit)?
    ) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    DroidLinkRepository.addDebugLog("Accessibility", "Gesture onCompleted: $label")
                    DroidLinkRepository.recordRemoteCommand(label)
                    onResult?.invoke(true, label)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.w(TAG, "Gesture cancelled by system: $label")
                    DroidLinkRepository.addDebugLog("Accessibility", "Gesture onCancelled: $label")
                    onResult?.invoke(false, "Gesture cancelled by system")
                }
            },
            mainHandler
        )

        DroidLinkRepository.addDebugLog("Accessibility", "dispatchGesture accepted=$accepted ($label)")
        if (!accepted) {
            Log.w(TAG, "dispatchGesture returned false for: $label")
            onResult?.invoke(false, "dispatchGesture rejected ($label)")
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
}
