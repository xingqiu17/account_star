package com.asterfall.accountbook.feature.capture

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.feature.settings.SectionTitle
import com.asterfall.accountbook.feature.settings.SettingDivider
import com.asterfall.accountbook.feature.settings.SettingRow
import com.asterfall.accountbook.feature.settings.SettingSwitchRow
import com.asterfall.accountbook.feature.settings.SettingsCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AutoCaptureScreen(
    model: AutoCaptureViewModel,
    requestPermission: (String) -> Unit,
    back: () -> Unit,
    mappings: () -> Unit
) {
    val config by model.config.collectAsStateWithLifecycle()
    val system by model.status.collectAsStateWithLifecycle()
    val phase by model.phase.collectAsStateWithLifecycle()
    val connected by BillNotificationListenerService.connected.collectAsStateWithLifecycle()
    val billConnected by BillAccessibilityService.connected.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<CaptureOption?>(null) }
    LifecycleResumeEffect(model) {
        model.refreshStatus(reconnect = true)
        onPauseOrDispose { }
    }
    LaunchedEffect(connected, phase, billConnected) {
        if (system != null || phase == RebindPhase.NO_ACCESS) model.refreshStatus(reconnect = false)
    }
    val status = system?.copy(
        connected = connected,
        phase = phase,
        accessibilityConnected = billConnected
    )
    dialog?.let { option ->
        val close = { dialog = null }
        when (option) {
            CaptureOption.BANKS, CaptureOption.CUSTOM -> BankDialog(option, config, model, close)
            else -> CaptureDetails(option, close)
        }
    }
    val pending by model.pending.collectAsStateWithLifecycle()
    pending?.let { CaptureDetails(it, { model.pending.value = null }, model::accept) }
    SourceConsent(model, requestPermission)
    if (SHOW_BILL_SYNC) model.billSync?.let { BillStartDialog(it) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
            }
            Text(stringResource(R.string.auto_capture), style = MaterialTheme.typography.titleLarge)
        }
        config.CaptureCards(status, model, mappings, { dialog = it }, model::requestAlertPermission)
    }
}

@Composable
private fun AutoCaptureConfig.CaptureCards(
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    mappings: () -> Unit,
    show: (CaptureOption) -> Unit,
    request: () -> Unit
) {
    val config = this
    val failed by model.failed.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
        item(key = "master") {
            SettingsCard {
                WithDetails(CaptureOption.MASTER, show) {
                    SettingSwitchRow(
                        R.string.capture_master,
                        config.masterEnabled,
                        true,
                        stringResource(status.summary(config)),
                        model::master
                    )
                }
            }
            if (failed) Warning(R.string.capture_failed)
        }
        item(key = "listener") { ListenerCard(config, status, model, show) }
        item(key = "accessibility") { AccessibilityCard(config, status, model, show) }
        item(key = "sms") { SmsCard(config, status, model, show) }
        item(key = "mappings") {
            SectionTitle(R.string.mapping_group)
            SettingsCard {
                SettingRow(
                    R.string.mappings,
                    stringResource(R.string.mapping_hint),
                    action = mappings
                )
            }
        }
        item(key = "alert") { AlertCard(config, status, model, show, request) }
        item(key = "status") { StatusCard(status, config, model) }
    }
}

@Composable
private fun SourceConsent(model: AutoCaptureViewModel, requestPermission: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val stage by lifecycle.currentStateAsState()
    val pendingPermissions by model.pendingPermissions.collectAsStateWithLifecycle()
    val activePermission by model.activePermission.collectAsStateWithLifecycle()
    val current = pendingPermissions.firstOrNull()
        .takeIf { activePermission == null }
        .takeIf { stage == Lifecycle.State.RESUMED }
    LaunchedEffect(current, activePermission) {
        if (current == null) return@LaunchedEffect
        val status = withContext(Dispatchers.IO) { CaptureStatusChecker.read(context) }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        if (current == CapturePermissionRequest.ACCESSIBILITY &&
            !status.accessibilityAccess
        ) {
            context.settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        if (current == CapturePermissionRequest.NOTIFICATION_ACCESS) {
            if (!status.access) {
                context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            } else {
                model.refreshStatus(reconnect = true)
            }
        }
        val request = status.runtimePermission(current)
        if (request == null) {
            model.consumePermission(current)
        } else if (model.beginPermissionLaunch(current)) {
            try {
                requestPermission(request)
            } catch (_: ActivityNotFoundException) {
                model.finishActivePermission()
            }
        }
    }
}

@Composable
private fun ListenerCard(
    config: AutoCaptureConfig,
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    show: (CaptureOption) -> Unit
) {
    val context = LocalContext.current
    val enabled = config.masterEnabled && config.notificationListenerEnabled
    SectionTitle(R.string.capture_sources)
    SettingsCard {
        CaptureSwitch(
            show,
            CaptureOption.LISTENER,
            config.notificationListenerEnabled,
            config.masterEnabled
        ) {
            model.request(CaptureOption.LISTENER, it)
        }
        if (enabled && status != null) ListenerDetails(status, model)
        status.listenerWarning(config)?.let { message ->
            Warning(message)
            if (status?.access == true) {
                TextButton(
                    onClick = model::retryReconnect,
                    enabled = status.phase != RebindPhase.COOLDOWN,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.capture_retry))
                }
            }
            TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }) { Text(stringResource(R.string.capture_open)) }
        }
        SettingDivider()
        CaptureSwitch(show, CaptureOption.WECHAT, config.wechatNotificationEnabled, enabled) {
            model.toggle(CaptureOption.WECHAT, it)
        }
        CaptureSwitch(show, CaptureOption.ALIPAY, config.alipayNotificationEnabled, enabled) {
            model.toggle(CaptureOption.ALIPAY, it)
        }
        CaptureSwitch(show, CaptureOption.BANK_APP, config.bankAppNotificationEnabled, enabled) {
            model.toggle(CaptureOption.BANK_APP, it)
        }
        CaptureSwitch(
            show,
            CaptureOption.BANK_SMS_NOTIFICATION,
            config.bankSmsNotificationEnabled,
            enabled
        ) {
            model.toggle(CaptureOption.BANK_SMS_NOTIFICATION, it)
        }
        SettingDivider()
        CaptureSwitch(show, CaptureOption.KEEP_ALIVE, config.keepAliveEnabled, enabled) {
            model.toggle(CaptureOption.KEEP_ALIVE, it)
        }
    }
}

@Composable
private fun AccessibilityCard(
    config: AutoCaptureConfig,
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    show: (CaptureOption) -> Unit
) {
    val context = LocalContext.current
    val option = CaptureOption.ACCESSIBILITY
    SectionTitle(R.string.capture_a11y_group)
    SettingsCard {
        CaptureSwitch(show, option, config.accessibilityEnabled, config.masterEnabled) {
            model.request(option, it)
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            AccessibilityChecks(status)
            TextButton(
                onClick = { context.settings(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.capture_a11y_settings)) }
        }
        SettingDivider()
        val page = CaptureOption.WECHAT_PAGE
        CaptureSwitch(show, page, config.wechatAccessibilityEnabled, config.billSyncEnabled) {
            model.toggle(page, it)
        }
        SettingDivider()
        val alipay = CaptureOption.ALIPAY_PAGE
        CaptureSwitch(show, alipay, config.alipayAccessibilityEnabled, config.billSyncEnabled) {
            model.toggle(alipay, it)
        }
        if (SHOW_BILL_SYNC) {
            model.billSync?.let {
                SettingDivider()
                BillSyncActions(it, status?.billSyncReady(config) == true)
            }
        }
    }
}

@Composable
private fun SmsCard(
    config: AutoCaptureConfig,
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    show: (CaptureOption) -> Unit
) {
    val context = LocalContext.current
    SectionTitle(R.string.capture_sms_group)
    SettingsCard {
        CaptureSwitch(show, CaptureOption.SMS, config.bankSmsEnabled, config.masterEnabled) {
            model.request(CaptureOption.SMS, it)
        }
        if (config.masterEnabled && config.bankSmsEnabled && status?.sms == false) {
            Warning(R.string.capture_no_sms) {
                context.settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            }
        }
        if (config.masterEnabled && config.bankSmsEnabled && status?.readSms == false) {
            ReadSmsHint(model) { context.settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
        }
        if (status != null && config.masterEnabled && config.missingBanks) {
            Warning(R.string.capture_no_banks)
        }
        SettingDivider()
        BankSources(config, show)
    }
}

@Composable
private fun AlertCard(
    config: AutoCaptureConfig,
    status: CaptureStatus?,
    model: AutoCaptureViewModel,
    show: (CaptureOption) -> Unit,
    request: () -> Unit
) {
    val context = LocalContext.current
    SectionTitle(R.string.capture_alert_group)
    SettingsCard {
        CaptureSwitch(show, CaptureOption.ALERT, config.captureAlertEnabled, config.masterEnabled) {
            model.toggle(CaptureOption.ALERT, it)
            if (it) request()
        }
        if (config.masterEnabled && config.captureAlertEnabled && status?.alerts == false) {
            Warning(R.string.capture_silent) {
                context.settings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
        }
    }
}

internal fun Context.settings(action: String) {
    val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    if (action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
        intent.putExtra(Settings.EXTRA_CHANNEL_ID, TEST_CHANNEL)
    }
    if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
        intent.data = Uri.fromParts("package", packageName, null)
    }
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.capture_manual, Toast.LENGTH_SHORT).show()
    }
}

// 仅本地使用，用户主动点击才请求；如上架 Play，需重新核查电池豁免政策。
@SuppressLint("BatteryLife")
private fun Context.requestBatteryExemption() {
    val app = Uri.fromParts("package", packageName, null)
    val intents = listOf(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
    )
    intents.forEach { intent ->
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            return@forEach
        } catch (_: SecurityException) {
            return@forEach
        }
    }
}

@Composable
private fun StatusCard(
    status: CaptureStatus?,
    config: AutoCaptureConfig,
    model: AutoCaptureViewModel
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    SectionTitle(R.string.capture_check)
    SettingsCard {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (expanded) R.string.capture_fold else R.string.capture_expand))
        }
        if (!expanded) return@SettingsCard
        DiagnosticsPanel(status, model, config.masterEnabled && config.notificationListenerEnabled)
        if (config.shouldKeepAlive && status?.ignoringBattery == false) {
            Text(
                stringResource(R.string.capture_battery_hint),
                Modifier.padding(horizontal = 16.dp)
            )
            TextButton(
                onClick = context::requestBatteryExemption,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.capture_battery_action))
            }
        }
        SettingDivider()
        Text(stringResource(R.string.capture_guide), Modifier.padding(16.dp))
    }
}
