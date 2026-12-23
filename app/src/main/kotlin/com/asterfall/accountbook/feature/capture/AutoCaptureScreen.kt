package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.feature.settings.SectionTitle
import com.asterfall.accountbook.feature.settings.SettingDivider
import com.asterfall.accountbook.feature.settings.SettingsCard

@Composable
internal fun AutoCaptureScreen(model: AutoCaptureViewModel, back: () -> Unit) {
    val config by model.config.collectAsStateWithLifecycle()
    val failed by model.failed.collectAsStateWithLifecycle()
    val pageConnected by BillAccessibilityService.connected.collectAsStateWithLifecycle()
    val connected by BillNotificationListenerService.connected.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var status by remember { mutableStateOf(CaptureStatusChecker.read(context)) }
    fun refresh() {
        status = CaptureStatusChecker.read(context)
    }
    LifecycleResumeEffect(connected, pageConnected) {
        refresh()
        onPauseOrDispose { }
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { refresh() }
    SourceConsent(model) { permission.launch(Manifest.permission.RECEIVE_SMS) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
            }
            Text(stringResource(R.string.auto_capture), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            SettingsCard {
                CaptureSwitch(
                    CaptureOption.MASTER,
                    config.masterEnabled,
                    summary = stringResource(status.summary(config)),
                    change = model::master
                )
            }
            if (failed) Warning(R.string.capture_failed)
            ListenerCard(config, status, model)
            PagesCard(config, status, model)
            SmsCard(config, status, model)
            AlertCard(config, status, model) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            StatusCard(status, config)
        }
    }
}

@Composable
private fun SourceConsent(model: AutoCaptureViewModel, requestSms: () -> Unit) {
    val context = LocalContext.current
    val pending by model.pending.collectAsStateWithLifecycle()
    pending?.let { CaptureDetails(it, { model.pending.value = null }, model::accept) }
    LaunchedEffect(model) {
        model.permissions.collect { option ->
            val status = CaptureStatusChecker.read(context)
            when (option) {
                CaptureOption.LISTENER -> if (!status.listener) {
                    context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }

                CaptureOption.PAGES -> if (!status.pages) {
                    context.settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                }

                CaptureOption.SMS -> if (!status.sms) requestSms()

                else -> Unit
            }
        }
    }
}

@Composable
private fun ListenerCard(
    config: AutoCaptureConfig,
    status: CaptureStatus,
    model: AutoCaptureViewModel
) {
    val context = LocalContext.current
    val enabled = config.masterEnabled && config.notificationListenerEnabled
    SectionTitle(R.string.capture_sources)
    SettingsCard {
        CaptureSwitch(
            CaptureOption.LISTENER,
            config.notificationListenerEnabled,
            config.masterEnabled
        ) {
            model.request(CaptureOption.LISTENER, it)
        }
        if (enabled && !status.listener) {
            Warning(
                if (status.access) R.string.capture_disconnected else R.string.capture_no_access
            ) {
                context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
        }
        SettingDivider()
        CaptureSwitch(CaptureOption.WECHAT, config.wechatNotificationEnabled, enabled) {
            model.toggle(CaptureOption.WECHAT, it)
        }
        CaptureSwitch(CaptureOption.ALIPAY, config.alipayNotificationEnabled, enabled) {
            model.toggle(CaptureOption.ALIPAY, it)
        }
        CaptureSwitch(CaptureOption.BANK_APP, config.bankAppNotificationEnabled, enabled) {
            model.toggle(CaptureOption.BANK_APP, it)
        }
        SettingDivider()
        CaptureSwitch(CaptureOption.KEEP_ALIVE, config.keepAliveEnabled, enabled) {
            model.toggle(CaptureOption.KEEP_ALIVE, it)
        }
    }
}

@Composable
private fun PagesCard(
    config: AutoCaptureConfig,
    status: CaptureStatus,
    model: AutoCaptureViewModel
) {
    val context = LocalContext.current
    val enabled = config.masterEnabled && config.accessibilityEnabled
    SectionTitle(R.string.capture_pages)
    SettingsCard {
        CaptureSwitch(CaptureOption.PAGES, config.accessibilityEnabled, config.masterEnabled) {
            model.request(CaptureOption.PAGES, it)
        }
        if (enabled && !status.pages) {
            val message = if (status.accessibilityAccess) {
                R.string.capture_page_offline
            } else {
                R.string.capture_page_denied
            }
            Warning(message) { context.settings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        }
        SettingDivider()
        CaptureSwitch(CaptureOption.WECHAT_PAGE, config.wechatAccessibilityEnabled, enabled) {
            model.toggle(CaptureOption.WECHAT_PAGE, it)
        }
        CaptureSwitch(CaptureOption.ALIPAY_PAGE, config.alipayAccessibilityEnabled, enabled) {
            model.toggle(CaptureOption.ALIPAY_PAGE, it)
        }
    }
}

@Composable
private fun SmsCard(config: AutoCaptureConfig, status: CaptureStatus, model: AutoCaptureViewModel) {
    val context = LocalContext.current
    SectionTitle(R.string.capture_sms_group)
    SettingsCard {
        CaptureSwitch(CaptureOption.SMS, config.bankSmsEnabled, config.masterEnabled) {
            model.request(CaptureOption.SMS, it)
        }
        if (config.masterEnabled && config.bankSmsEnabled && !status.sms) {
            Warning(R.string.capture_no_sms) {
                context.settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            }
        }
        if (config.masterEnabled && config.missingBanks) Warning(R.string.capture_no_banks)
        SettingDivider()
        BankSources(config, model)
    }
}

@Composable
private fun AlertCard(
    config: AutoCaptureConfig,
    status: CaptureStatus,
    model: AutoCaptureViewModel,
    request: () -> Unit
) {
    val context = LocalContext.current
    SectionTitle(R.string.capture_alert_group)
    SettingsCard {
        CaptureSwitch(CaptureOption.ALERT, config.captureAlertEnabled, config.masterEnabled) {
            model.toggle(CaptureOption.ALERT, it)
            if (it && !status.post) request()
        }
        if (config.masterEnabled && config.captureAlertEnabled && !status.alerts) {
            Warning(R.string.capture_silent) {
                context.settings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
        }
    }
}

private fun Context.settings(action: String) {
    val intent = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
        intent.data = Uri.fromParts("package", packageName, null)
    }
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.capture_manual, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun Warning(message: Int, settings: (() -> Unit)? = null) {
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
private fun StatusCard(status: CaptureStatus, config: AutoCaptureConfig) {
    val context = LocalContext.current
    SectionTitle(R.string.capture_check)
    SettingsCard {
        Column(Modifier.padding(16.dp)) {
            val checks = listOf(
                R.string.capture_access to status.access,
                R.string.capture_connection to status.connected,
                R.string.capture_page_access to status.accessibilityAccess,
                R.string.capture_page_connection to status.accessibilityConnected,
                R.string.capture_sms_permission to status.sms,
                R.string.capture_post to status.post,
                R.string.capture_system to status.notifications,
                R.string.capture_channel to status.channel,
                R.string.capture_battery to status.ignoringBattery
            )
            checks.forEach { (label, ok) ->
                val value = if (ok) R.string.capture_ok else R.string.capture_unavailable
                Text(
                    stringResource(
                        R.string.capture_check_line,
                        stringResource(label),
                        stringResource(value)
                    )
                )
            }
        }
        if (config.masterEnabled && config.accessibilityEnabled && !status.pages) {
            TextButton(onClick = { context.settings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }) {
                Text(stringResource(R.string.capture_page_settings))
            }
        }
        if (config.shouldKeepAlive && !status.ignoringBattery) {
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
