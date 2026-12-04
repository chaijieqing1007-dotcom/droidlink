package com.example.droidlink.shizuku

import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.annotation.Keep
import com.example.droidlink.IShizukuControlService
import java.lang.reflect.Method
import kotlin.system.exitProcess

@Keep
class ShizukuShellService : IShizukuControlService.Stub() {

    companion object {
        private const val TAG = "ShizukuShellService"
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH = 2
    }

    private val inputManagerInterface: Any? by lazy {
        runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "input") as? IBinder ?: return@runCatching null
            val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            asInterface.invoke(null, binder)
        }.onFailure {
            Log.w(TAG, "Failed to obtain IInputManager via reflection", it)
        }.getOrNull()
    }

    private val injectMethod: Method? by lazy {
        val mgr = inputManagerInterface ?: return@lazy null
        runCatching {
            mgr.javaClass.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
        }.onFailure {
            Log.w(TAG, "injectInputEvent(InputEvent, int) not found", it)
        }.getOrNull()
    }

    override fun tap(x: Float, y: Float, durationMs: Long): Boolean {
        val clampedDuration = durationMs.coerceIn(40L, 2000L)
        val downTime = SystemClock.uptimeMillis()

        val downSent = injectTouchEvent(
            downTime = downTime,
            eventTime = downTime,
            action = MotionEvent.ACTION_DOWN,
            x = x,
            y = y,
            mode = INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        )
        if (!downSent) {
            return if (clampedDuration >= 300L) {
                runShellCommand(
                    "input", "swipe",
                    x.toInt().toString(), y.toInt().toString(),
                    x.toInt().toString(), y.toInt().toString(),
                    clampedDuration.toString()
                )
            } else {
                runShellCommand("input", "tap", x.toInt().toString(), y.toInt().toString())
            }
        }

        if (clampedDuration > 0L) {
            runCatching { Thread.sleep(clampedDuration) }
        }

        val moveTime = SystemClock.uptimeMillis()
        injectTouchEvent(
            downTime = downTime,
            eventTime = moveTime,
            action = MotionEvent.ACTION_MOVE,
            x = x + 0.5f,
            y = y + 0.5f,
            mode = INJECT_INPUT_EVENT_MODE_ASYNC
        )

        val upTime = SystemClock.uptimeMillis()
        return injectTouchEvent(
            downTime = downTime,
            eventTime = upTime,
            action = MotionEvent.ACTION_UP,
            x = x,
            y = y,
            mode = INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        )
    }

    override fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): Boolean {
        val clampedDuration = durationMs.coerceIn(60L, 2500L)
        val steps = (clampedDuration / 16L).toInt().coerceIn(4, 60)
        val stepDelayMs = (clampedDuration / steps).coerceAtLeast(4L)
        val downTime = SystemClock.uptimeMillis()

        val downSent = injectTouchEvent(
            downTime = downTime,
            eventTime = downTime,
            action = MotionEvent.ACTION_DOWN,
            x = x1,
            y = y1,
            mode = INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        )
        if (!downSent) {
            return runShellCommand(
                "input", "swipe",
                x1.toInt().toString(), y1.toInt().toString(),
                x2.toInt().toString(), y2.toInt().toString(),
                clampedDuration.toString()
            )
        }

        for (i in 1..steps) {
            runCatching { Thread.sleep(stepDelayMs) }
            val progress = i.toFloat() / steps.toFloat()
            val curX = x1 + (x2 - x1) * progress
            val curY = y1 + (y2 - y1) * progress
            injectTouchEvent(
                downTime = downTime,
                eventTime = SystemClock.uptimeMillis(),
                action = MotionEvent.ACTION_MOVE,
                x = curX,
                y = curY,
                mode = INJECT_INPUT_EVENT_MODE_ASYNC
            )
        }

        return injectTouchEvent(
            downTime = downTime,
            eventTime = SystemClock.uptimeMillis(),
            action = MotionEvent.ACTION_UP,
            x = x2,
            y = y2,
            mode = INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        )
    }

    override fun keyEvent(keyCode: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val downEvent = KeyEvent(
            now,
            now,
            KeyEvent.ACTION_DOWN,
            keyCode,
            0,
            0,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            KeyEvent.FLAG_FROM_SYSTEM,
            InputDevice.SOURCE_KEYBOARD
        )
        val upEvent = KeyEvent(
            now,
            SystemClock.uptimeMillis(),
            KeyEvent.ACTION_UP,
            keyCode,
            0,
            0,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            KeyEvent.FLAG_FROM_SYSTEM,
            InputDevice.SOURCE_KEYBOARD
        )

        val injected = injectEvent(downEvent, INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH) &&
            injectEvent(upEvent, INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH)
        if (injected) return true

        return runShellCommand("input", "keyevent", keyCode.toString())
    }

    override fun expandNotifications(): Boolean {
        return runShellCommand("cmd", "statusbar", "expand-notifications")
    }

    override fun inputAsciiText(text: String): Boolean {
        if (text.isEmpty()) return false
        return runShellCommand("input", "text", text)
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun injectTouchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        mode: Int
    ): Boolean {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f
                size = 1f
            }
        )
        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0
        ) ?: return false

        return try {
            injectEvent(event, mode)
        } finally {
            event.recycle()
        }
    }

    private fun injectEvent(event: InputEvent, mode: Int): Boolean {
        val mgr = inputManagerInterface ?: return false
        val method = injectMethod ?: return false
        return runCatching {
            (method.invoke(mgr, event, mode) as? Boolean) == true
        }.onFailure {
            Log.w(TAG, "injectInputEvent failed", it)
        }.getOrDefault(false)
    }

    private fun runShellCommand(vararg args: String): Boolean {
        return runCatching {
            val process = ProcessBuilder(*args)
                .redirectErrorStream(true)
                .start()
            val exitCode = process.waitFor()
            exitCode == 0
        }.onFailure {
            Log.w(TAG, "Shell fallback command failed: ${args.joinToString(" ")}", it)
        }.getOrDefault(false)
    }
}
