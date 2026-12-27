package com.asterfall.accountbook.domain.model

sealed interface CaptureDiagnosticEvent {
    data object Connected : CaptureDiagnosticEvent
    data object Disconnected : CaptureDiagnosticEvent
    data object ValidSource : CaptureDiagnosticEvent
}

enum class ReconnectOutcome : CaptureDiagnosticEvent { CONNECTED, TIMEOUT, NO_ACCESS, FAILED }

enum class SelfTestOutcome : CaptureDiagnosticEvent {
    PASSED,
    TIMEOUT,
    BLOCKED_PERMISSION,
    BLOCKED_CHANNEL,
    NOT_CONNECTED,
    FAILED
}

data class CaptureDiagnostics(
    val lastConnectedAtMillis: Long? = null,
    val lastDisconnectedAtMillis: Long? = null,
    val lastValidSourceNotificationAtMillis: Long? = null,
    val lastAutoReconnectAtMillis: Long? = null,
    val lastAutoReconnectResult: ReconnectOutcome? = null,
    val lastSelfTestAtMillis: Long? = null,
    val lastSelfTestResult: SelfTestOutcome? = null,
    val disconnectTimestamps24h: List<Long> = emptyList()
)
