package com.example.droidlink.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DroidLinkRepository {
    private const val MAX_LOG_LINES = 80
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    private val _isAccessibilityEnabled = MutableStateFlow(false)
    val isAccessibilityEnabled: StateFlow<Boolean> = _isAccessibilityEnabled.asStateFlow()

    private val _isAccessibilityEnabledInSettings = MutableStateFlow(false)
    val isAccessibilityEnabledInSettings: StateFlow<Boolean> =
        _isAccessibilityEnabledInSettings.asStateFlow()

    private val _hostState = MutableStateFlow(HostServiceState())
    val hostState: StateFlow<HostServiceState> = _hostState.asStateFlow()

    private val _debugLogs = MutableStateFlow<List<String>>(emptyList())
    val debugLogs: StateFlow<List<String>> = _debugLogs.asStateFlow()

    private val _nodeClickCompatMode = MutableStateFlow(false)
    val nodeClickCompatMode: StateFlow<Boolean> = _nodeClickCompatMode.asStateFlow()

    fun setAccessibilityEnabled(enabled: Boolean) {
        _isAccessibilityEnabled.value = enabled
        if (enabled) {
            _isAccessibilityEnabledInSettings.value = true
        }
    }

    fun setAccessibilityEnabledInSettings(enabledInSettings: Boolean) {
        _isAccessibilityEnabledInSettings.value = enabledInSettings
    }

    fun setNodeClickCompatMode(enabled: Boolean) {
        if (_nodeClickCompatMode.value != enabled) {
            _nodeClickCompatMode.value = enabled
            addDebugLog("Accessibility", "Node-click compat mode -> $enabled")
        }
    }

    fun updateHostState(transform: (HostServiceState) -> HostServiceState) {
        _hostState.update(transform)
    }

    fun resetHostState() {
        _hostState.value = HostServiceState()
    }

    fun recordRemoteCommand(label: String) {
        _hostState.update { current ->
            current.copy(
                commandCount = current.commandCount + 1,
                lastCommandLabel = label
            )
        }
    }

    fun addDebugLog(source: String, message: String) {
        val stamp = timeFormat.get()?.format(Date()) ?: "--:--:--"
        val entry = "[$stamp][$source] $message"
        _debugLogs.update { list ->
            val next = list + entry
            if (next.size > MAX_LOG_LINES) next.takeLast(MAX_LOG_LINES) else next
        }
    }

    fun clearDebugLogs() {
        _debugLogs.value = emptyList()
    }
}
