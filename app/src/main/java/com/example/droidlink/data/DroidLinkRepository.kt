package com.example.droidlink.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object DroidLinkRepository {
    private val _isAccessibilityEnabled = MutableStateFlow(false)
    val isAccessibilityEnabled: StateFlow<Boolean> = _isAccessibilityEnabled.asStateFlow()

    private val _isAccessibilityEnabledInSettings = MutableStateFlow(false)
    val isAccessibilityEnabledInSettings: StateFlow<Boolean> =
        _isAccessibilityEnabledInSettings.asStateFlow()

    private val _hostState = MutableStateFlow(HostServiceState())
    val hostState: StateFlow<HostServiceState> = _hostState.asStateFlow()

    fun setAccessibilityEnabled(enabled: Boolean) {
        _isAccessibilityEnabled.value = enabled
        if (enabled) {
            _isAccessibilityEnabledInSettings.value = true
        }
    }

    fun setAccessibilityEnabledInSettings(enabledInSettings: Boolean) {
        _isAccessibilityEnabledInSettings.value = enabledInSettings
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
}
