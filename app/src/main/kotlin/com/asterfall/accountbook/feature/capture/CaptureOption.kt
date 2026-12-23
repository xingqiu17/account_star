package com.asterfall.accountbook.feature.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.asterfall.accountbook.R
import com.asterfall.accountbook.feature.settings.SettingSwitchRow
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction

internal enum class CaptureOption(
    val title: Int,
    val summary: Int,
    val benefit: Int,
    val risk: Int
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
    WECHAT(
        R.string.capture_wechat,
        R.string.capture_wechat_hint,
        R.string.capture_wechat_use,
        R.string.capture_wechat_risk
    ),
    ALIPAY(
        R.string.capture_alipay,
        R.string.capture_alipay_hint,
        R.string.capture_alipay_use,
        R.string.capture_alipay_risk
    ),
    BANK_APP(
        R.string.capture_bank_app,
        R.string.capture_bank_app_hint,
        R.string.capture_bank_app_use,
        R.string.capture_bank_app_risk
    ),
    KEEP_ALIVE(
        R.string.capture_keep_alive,
        R.string.capture_keep_alive_hint,
        R.string.capture_keep_alive_use,
        R.string.capture_keep_alive_risk
    ),
    PAGES(
        R.string.capture_pages,
        R.string.capture_pages_hint,
        R.string.capture_pages_use,
        R.string.capture_pages_risk
    ),
    WECHAT_PAGE(
        R.string.capture_wechat_page,
        R.string.capture_wechat_page_hint,
        R.string.capture_wechat_page_use,
        R.string.capture_wechat_page_risk
    ),
    ALIPAY_PAGE(
        R.string.capture_alipay_page,
        R.string.capture_alipay_page_hint,
        R.string.capture_alipay_page_use,
        R.string.capture_alipay_page_risk
    ),
    SMS(
        R.string.capture_sms,
        R.string.capture_sms_hint,
        R.string.capture_sms_use,
        R.string.capture_sms_risk
    ),
    BANKS(
        R.string.capture_banks,
        R.string.capture_bank_count,
        R.string.capture_banks_use,
        R.string.capture_banks_risk
    ),
    CUSTOM(
        R.string.capture_custom,
        R.string.capture_custom_count,
        R.string.capture_custom_use,
        R.string.capture_custom_risk
    ),
    ALERT(
        R.string.capture_alert,
        R.string.capture_alert_hint,
        R.string.capture_alert_use,
        R.string.capture_alert_risk
    )
}

@Composable
internal fun CaptureSwitch(
    option: CaptureOption,
    checked: Boolean,
    enabled: Boolean = true,
    summary: String = stringResource(option.summary),
    change: (Boolean) -> Unit
) {
    WithDetails(option) {
        SettingSwitchRow(option.title, checked, enabled, summary, change)
    }
}

@Composable
internal fun WithDetails(option: CaptureOption, content: @Composable () -> Unit) {
    var showing by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { content() }
        IconButton(onClick = { showing = true }) {
            Icon(
                painterResource(R.drawable.ic_action_info),
                stringResource(R.string.capture_info, stringResource(option.title)),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (showing) CaptureDetails(option, { showing = false })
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
        Text(stringResource(option.benefit))
        Text(stringResource(R.string.capture_risk), fontWeight = FontWeight.Bold)
        Text(stringResource(option.risk))
        if (accept != null) Text(stringResource(R.string.capture_offline))
    }
}
