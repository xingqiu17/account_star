package com.asterfall.accountbook.feature.capture

import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import com.asterfall.accountbook.domain.model.ReconnectOutcome
import com.asterfall.accountbook.domain.model.SelfTestOutcome
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

private fun SelfTestOutcome?.label() = when (this) {
    SelfTestOutcome.PASSED -> R.string.capture_test_passed
    SelfTestOutcome.TIMEOUT -> R.string.capture_test_timeout
    SelfTestOutcome.BLOCKED_PERMISSION -> R.string.capture_test_permission
    SelfTestOutcome.BLOCKED_CHANNEL -> R.string.capture_test_channel
    SelfTestOutcome.NOT_CONNECTED -> R.string.capture_test_disconnected
    SelfTestOutcome.FAILED -> R.string.capture_test_failed
    null -> R.string.capture_no_record
}

private fun ReconnectOutcome?.label() = when (this) {
    ReconnectOutcome.CONNECTED -> R.string.capture_connected
    ReconnectOutcome.TIMEOUT -> R.string.capture_timed_out
    ReconnectOutcome.NO_ACCESS -> R.string.capture_unauthorized
    ReconnectOutcome.FAILED -> R.string.capture_connection_error
    null -> R.string.capture_no_record
}

@Composable
private fun Line(label: Int, value: String) {
    Text(stringResource(R.string.capture_check_line, stringResource(label), value))
}

@Composable
internal fun ListenerDetails(status: CaptureStatus, model: AutoCaptureViewModel) {
    val context = LocalContext.current
    val records by model.diagnostics.collectAsStateWithLifecycle(CaptureDiagnostics())
    val testing by model.testing.collectAsStateWithLifecycle()
    val result = records.lastSelfTestResult
    Column(Modifier.padding(horizontal = 16.dp)) {
        val access =
            if (status.access) R.string.capture_authorized else R.string.capture_unauthorized
        Line(R.string.capture_access, stringResource(access))
        Line(R.string.capture_connection, stringResource(status.connectionState.label))
        Line(R.string.capture_last_test, stringResource(result.label()))
        TextButton(
            onClick = model.testListener,
            enabled = status.listener && !testing,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(if (testing) R.string.capture_testing else R.string.capture_test))
        }
        Text(
            stringResource(R.string.capture_test_scope),
            style = MaterialTheme.typography.bodySmall
        )
        val action = when (result) {
            SelfTestOutcome.BLOCKED_PERMISSION -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            SelfTestOutcome.BLOCKED_CHANNEL -> Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            else -> null
        }
        if (action != null) {
            TextButton(onClick = { context.settings(action) }) {
                Text(stringResource(R.string.capture_test_settings))
            }
        }
    }
}

@Composable
internal fun AccessibilityChecks(status: CaptureStatus?) {
    val access = when (status?.accessibilityAccess) {
        true -> R.string.capture_authorized
        false -> R.string.capture_unauthorized
        null -> R.string.capture_checking
    }
    val connection = when (status?.accessibilityConnected) {
        true -> R.string.capture_connected
        false -> R.string.capture_a11y_offline
        null -> R.string.capture_checking
    }
    Line(R.string.capture_a11y_access, stringResource(access))
    Line(R.string.capture_a11y_connection, stringResource(connection))
}

@Composable
internal fun DiagnosticsPanel(
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    enabled: Boolean
) {
    val records by model.diagnostics.collectAsStateWithLifecycle(CaptureDiagnostics())
    val failed by model.clearFailed.collectAsStateWithLifecycle()
    Column(Modifier.padding(16.dp)) {
        val checks = listOf(
            R.string.capture_access to status?.access,
            R.string.capture_connection to status?.connected,
            R.string.capture_sms_permission to status?.sms,
            R.string.capture_read_sms_permission to status?.readSms,
            R.string.capture_post to status?.post,
            R.string.capture_system to status?.notifications,
            R.string.capture_channel to status?.channel,
            R.string.capture_battery to status?.ignoringBattery
        )
        checks.forEach { (label, ok) ->
            val value = when {
                status == null -> R.string.capture_checking
                label == R.string.capture_connection && enabled -> status.connectionState.label
                ok == true -> R.string.capture_ok
                else -> R.string.capture_unavailable
            }
            Line(label, stringResource(value))
        }
        AccessibilityChecks(status)
        Summary(records)
        TextButton(onClick = model::clearDiagnostics, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.capture_clear))
        }
        if (failed) Warning(R.string.capture_clear_failed)
    }
}

@Composable
private fun Summary(records: CaptureDiagnostics) {
    val empty = stringResource(R.string.capture_no_record)
    fun time(millis: Long?) = millis?.let {
        timeFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
    } ?: empty
    Text(stringResource(R.string.capture_local), Modifier.padding(vertical = 8.dp))
    Line(R.string.capture_last_connected, time(records.lastConnectedAtMillis))
    Line(R.string.capture_last_disconnected, time(records.lastDisconnectedAtMillis))
    Line(R.string.capture_last_source, time(records.lastValidSourceNotificationAtMillis))
    Line(R.string.capture_last_rebind, time(records.lastAutoReconnectAtMillis))
    Line(R.string.capture_rebind_result, stringResource(records.lastAutoReconnectResult.label()))
    Line(R.string.capture_test_time, time(records.lastSelfTestAtMillis))
    Line(R.string.capture_last_test, stringResource(records.lastSelfTestResult.label()))
    Line(R.string.capture_disconnect_count, records.disconnectTimestamps24h.size.toString())
}
