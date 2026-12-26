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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.asterfall.accountbook.feature.settings.SettingRow
import com.asterfall.accountbook.feature.settings.SettingsCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CONNECTION_GRACE = 2_000L

@Composable
internal fun AutoCaptureScreen(
    model: AutoCaptureViewModel,
    back: () -> Unit,
    mappings: () -> Unit
) {
    val config by model.config.collectAsStateWithLifecycle()
    val failed by model.failed.collectAsStateWithLifecycle()
    val connected by BillNotificationListenerService.connected.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var system by remember { mutableStateOf(CaptureStatusChecker.read(context)) }
    var attempt by remember { mutableIntStateOf(0) }
    fun refresh() {
        system = CaptureStatusChecker.read(context)
    }
    fun reconnect() {
        refresh()
        attempt++
        scope.launch { CaptureKeepAlive.reconnect(context) }
    }
    LifecycleResumeEffect(Unit) {
        reconnect()
        onPauseOrDispose { }
    }
    val waiting = config.masterEnabled && config.notificationListenerEnabled &&
        system.access && !connected
    val status = system.copy(connected = connected, reconnecting = reconnecting(waiting, attempt))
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
            ListenerCard(config, status, model, ::reconnect)
            SmsCard(config, status, model)
            SectionTitle(R.string.mapping_group)
            SettingsCard {
                SettingRow(
                    R.string.mappings,
                    stringResource(R.string.mapping_hint),
                    action = mappings
                )
            }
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
private fun reconnecting(waiting: Boolean, attempt: Int): Boolean {
    var buffering by remember(waiting, attempt) { mutableStateOf(waiting) }
    LaunchedEffect(waiting, attempt) {
        if (waiting) {
            delay(CONNECTION_GRACE)
            buffering = false
        }
    }
    return buffering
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
                CaptureOption.LISTENER -> if (!status.access) {
                    context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                } else {
                    CaptureKeepAlive.reconnect(context, onEnable = true)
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
    model: AutoCaptureViewModel,
    reconnect: () -> Unit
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
        if (status.reconnecting) {
            Text(stringResource(R.string.capture_reconnecting), Modifier.padding(16.dp, 8.dp))
        } else if (enabled && !status.listener) {
            if (status.access) {
                Warning(R.string.capture_disconnected)
                TextButton(onClick = reconnect, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.capture_retry))
                }
            } else {
                Warning(R.string.capture_no_access)
            }
            TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                context.settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }) { Text(stringResource(R.string.capture_open)) }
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
        CaptureSwitch(
            CaptureOption.BANK_SMS_NOTIFICATION,
            config.bankSmsNotificationEnabled,
            enabled
        ) {
            model.toggle(CaptureOption.BANK_SMS_NOTIFICATION, it)
        }
        SettingDivider()
        CaptureSwitch(CaptureOption.KEEP_ALIVE, config.keepAliveEnabled, enabled) {
            model.toggle(CaptureOption.KEEP_ALIVE, it)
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
                R.string.capture_sms_permission to status.sms,
                R.string.capture_post to status.post,
                R.string.capture_system to status.notifications,
                R.string.capture_channel to status.channel,
                R.string.capture_battery to status.ignoringBattery
            )
            checks.forEach { (label, ok) ->
                val value = when {
                    ok -> R.string.capture_ok

                    label == R.string.capture_connection && status.reconnecting ->
                        R.string.capture_reconnecting

                    else -> R.string.capture_unavailable
                }
                Text(
                    stringResource(
                        R.string.capture_check_line,
                        stringResource(label),
                        stringResource(value)
                    )
                )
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
