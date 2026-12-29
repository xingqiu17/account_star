package com.asterfall.accountbook.feature.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.feature.settings.SettingSwitchRow
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction

internal enum class CaptureOption(
    val title: Int,
    val summary: Int,
    val benefit: Int? = null,
    val risk: Int? = null
) {
    MASTER(
        R.string.capture_master,
        R.string.capture_paused,
        R.string.capture_master_use,
        R.string.capture_master_risk
    ),
    LISTENER(
        R.string.capture_listener,
        R.string.capture_privacy,
        R.string.capture_listener_use,
        R.string.capture_listener_risk
    ),
    WECHAT(R.string.capture_wechat, R.string.capture_wechat_hint),
    ALIPAY(R.string.capture_alipay, R.string.capture_alipay_hint),
    BANK_APP(R.string.capture_bank_app, R.string.capture_bank_app_hint),
    BANK_SMS_NOTIFICATION(
        R.string.capture_sms_notification,
        R.string.capture_sms_notification_hint,
        R.string.capture_sms_notification_use,
        R.string.capture_sms_notification_risk
    ),
    KEEP_ALIVE(
        R.string.capture_keep_alive,
        R.string.capture_keep_alive_hint,
        R.string.capture_keep_alive_use,
        R.string.capture_keep_alive_risk
    ),
    WECHAT_PAGE(R.string.capture_wechat_page, R.string.capture_wechat_page_hint),
    ALIPAY_PAGE(R.string.capture_alipay_page, R.string.capture_alipay_page_hint),
    ACCESSIBILITY(
        R.string.capture_a11y,
        R.string.capture_a11y_hint,
        R.string.capture_a11y_use,
        R.string.capture_a11y_risk
    ),
    SMS(
        R.string.capture_sms,
        R.string.capture_sms_hint,
        R.string.capture_sms_use,
        R.string.capture_sms_risk
    ),
    BANKS(R.string.capture_banks, R.string.capture_bank_count),
    CUSTOM(R.string.capture_custom, R.string.capture_custom_count),
    ALERT(
        R.string.capture_alert,
        R.string.capture_alert_hint,
        R.string.capture_alert_use,
        R.string.capture_alert_risk
    )
}

@Composable
internal fun CaptureSwitch(
    show: (CaptureOption) -> Unit,
    option: CaptureOption,
    checked: Boolean,
    enabled: Boolean = true,
    change: (Boolean) -> Unit
) {
    WithDetails(option, show) {
        SettingSwitchRow(option.title, checked, enabled, stringResource(option.summary), change)
    }
}

@Composable
internal fun ReadSmsHint(model: AutoCaptureViewModel, settings: () -> Unit) {
    var retried by rememberSaveable { mutableStateOf(false) }
    Text(
        stringResource(R.string.capture_no_read_sms),
        Modifier.padding(16.dp, 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
        retried = true
        model.permissions.enqueuePermission(CapturePermissionRequest.READ_SMS)
    }) { Text(stringResource(R.string.capture_grant_read_sms)) }
    if (retried) {
        TextButton(modifier = Modifier.fillMaxWidth(), onClick = settings) {
            Text(stringResource(R.string.capture_open))
        }
    }
}

@Composable
internal fun Warning(message: Int, settings: (() -> Unit)? = null) {
    Text(
        stringResource(message),
        Modifier.padding(16.dp, 8.dp),
        color = MaterialTheme.colorScheme.error
    )
    if (settings != null) {
        TextButton(onClick = settings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.capture_open))
        }
    }
}

@Composable
internal fun WithDetails(
    option: CaptureOption,
    show: (CaptureOption) -> Unit,
    content: @Composable () -> Unit
) {
    if (option.benefit == null) return content()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { content() }
        IconButton(onClick = { show(option) }) {
            Icon(
                painterResource(R.drawable.ic_action_info),
                stringResource(R.string.capture_info, stringResource(option.title)),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun CaptureDetails(
    option: CaptureOption,
    close: () -> Unit,
    accept: (() -> Unit)? = null
) {
    val label = if (accept == null) R.string.confirm else R.string.capture_consent
    AccountBookDialog(
        dismiss = close,
        title = stringResource(option.title),
        confirm = DialogAction(label, click = accept ?: close),
        cancelLabel = if (accept == null) null else R.string.cancel
    ) {
        Text(stringResource(R.string.capture_benefit), fontWeight = FontWeight.Bold)
        Text(stringResource(requireNotNull(option.benefit)))
        Text(stringResource(R.string.capture_risk), fontWeight = FontWeight.Bold)
        Text(stringResource(requireNotNull(option.risk)))
    }
}
