package com.example.droidlink.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.droidlink.data.DroidLinkRepository
import org.json.JSONObject

class RemoteControlAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "DroidLinkAccessibility"
        var instance: RemoteControlAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DroidLinkRepository.setAccessibilityEnabled(true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        DroidLinkRepository.setAccessibilityEnabled(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            DroidLinkRepository.setAccessibilityEnabled(false)
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun handleCommand(jsonStr: String) {
        try {
            val json = JSONObject(jsonStr)
            val (w, h) = getScreenSize()
            when (json.optString("type")) {
                "tap" -> {
                    val x = (json.getDouble("x").coerceIn(0.0, 1.0) * w).toFloat()
                    val y = (json.getDouble("y").coerceIn(0.0, 1.0) * h).toFloat()
                    val duration = json.optLong("duration", 50L).coerceIn(40L, 2000L)
                    performGesture(Path().apply { moveTo(x, y) }, duration)
                    val label = if (duration >= 300L) {
                        "Long press (${x.toInt()}, ${y.toInt()})"
                    } else {
                        "Tap (${x.toInt()}, ${y.toInt()})"
                    }
                    DroidLinkRepository.recordRemoteCommand(label)
                }

                "swipe" -> {
                    val x1 = (json.getDouble("x1").coerceIn(0.0, 1.0) * w).toFloat()
                    val y1 = (json.getDouble("y1").coerceIn(0.0, 1.0) * h).toFloat()
                    val x2 = (json.getDouble("x2").coerceIn(0.0, 1.0) * w).toFloat()
                    val y2 = (json.getDouble("y2").coerceIn(0.0, 1.0) * h).toFloat()
                    val duration = json.optLong("duration", 250L).coerceIn(50L, 2000L)
                    performGesture(
                        Path().apply {
                            moveTo(x1, y1)
                            lineTo(x2, y2)
                        },
                        duration
                    )
                    DroidLinkRepository.recordRemoteCommand("Swipe (${duration}ms)")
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
                        DroidLinkRepository.recordRemoteCommand("Action: $action")
                    }
                }

                "text" -> {
                    val text = json.optString("text", "")
                    if (text.isNotEmpty()) {
                        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        focused?.let { node ->
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    text
                                )
                            }
                            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            DroidLinkRepository.recordRemoteCommand("Text input")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to handle remote command: $jsonStr", e)
        }
    }

    private fun performGesture(path: Path, durationMs: Long) {
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }
}
