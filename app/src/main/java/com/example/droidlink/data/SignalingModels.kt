package com.example.droidlink.data

import org.json.JSONObject

object DroidLinkDefaults {
    const val DEFAULT_WS_URL = "wss://ais-dev-5mjfebjycznsntkfczcj3q-227562115107.asia-east1.run.app/ws"
    const val DEFAULT_ROOM_ID = "phone-1"
    const val STUN_SERVER = "stun:stun.l.google.com:19302"
}

enum class SignalingMode {
    FIREBASE_CLOUD,
    CUSTOM_WS
}

enum class HostConnectionPhase {
    IDLE,
    CONNECTING_SIGNALING,
    WAITING_FOR_VIEWER,
    NEGOTIATING,
    CONNECTED,
    ERROR
}

enum class ViewerConnectionPhase {
    DISCONNECTED,
    CONNECTING_SIGNALING,
    WAITING_FOR_HOST,
    NEGOTIATING,
    CONNECTED,
    ERROR
}

enum class GlobalAction(val wireValue: String) {
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    NOTIFICATIONS("notifications")
}

sealed interface RemoteCommand {
    fun toJsonString(): String

    data class Tap(val x: Float, val y: Float, val durationMs: Long = 80L) : RemoteCommand {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", "tap")
            put("x", x.coerceIn(0f, 1f).toDouble())
            put("y", y.coerceIn(0f, 1f).toDouble())
            put("duration", durationMs.coerceIn(60L, 2000L))
        }.toString()
    }

    data class Swipe(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val durationMs: Long
    ) : RemoteCommand {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", "swipe")
            put("x1", x1.coerceIn(0f, 1f).toDouble())
            put("y1", y1.coerceIn(0f, 1f).toDouble())
            put("x2", x2.coerceIn(0f, 1f).toDouble())
            put("y2", y2.coerceIn(0f, 1f).toDouble())
            put("duration", durationMs.coerceIn(50L, 2000L))
        }.toString()
    }

    data class Global(val action: GlobalAction) : RemoteCommand {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", "global")
            put("action", action.wireValue)
        }.toString()
    }

    data class Text(val text: String) : RemoteCommand {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", "text")
            put("text", text)
        }.toString()
    }

    data object Ping : RemoteCommand {
        override fun toJsonString(): String = JSONObject().apply {
            put("type", "ping")
        }.toString()
    }
}

data class HostServiceState(
    val isRunning: Boolean = false,
    val phase: HostConnectionPhase = HostConnectionPhase.IDLE,
    val roomId: String = DroidLinkDefaults.DEFAULT_ROOM_ID,
    val statusDetail: String = "Ready to host",
    val errorMessage: String? = null,
    val isCapturingScreen: Boolean = false,
    val signalingConnected: Boolean = false,
    val peerConnected: Boolean = false,
    val dataChannelOpen: Boolean = false,
    val commandCount: Int = 0,
    val lastCommandLabel: String? = null
)

data class ViewerSessionState(
    val phase: ViewerConnectionPhase = ViewerConnectionPhase.DISCONNECTED,
    val statusDetail: String = "Disconnected",
    val errorMessage: String? = null,
    val dataChannelOpen: Boolean = false,
    val remoteVideoWidth: Int = 0,
    val remoteVideoHeight: Int = 0
)
