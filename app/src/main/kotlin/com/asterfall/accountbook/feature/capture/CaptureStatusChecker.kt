package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig

internal data class CaptureStatus(
    val access: Boolean,
    val connected: Boolean,
    val sms: Boolean,
    val post: Boolean,
    val notifications: Boolean,
    val channel: Boolean = true,
    val ignoringBattery: Boolean = true,
    val reconnecting: Boolean = false,
    val readSms: Boolean = false
) {
    val alerts get() = post && notifications && channel
    val listener get() = access && connected

    fun ready(config: AutoCaptureConfig): Boolean = with(config) {
        val apps =
            wechatNotificationEnabled || alipayNotificationEnabled || bankAppNotificationEnabled ||
                bankSmsNotificationEnabled
        val fromApps = notificationListenerEnabled && listener && apps
        val fromSms = bankSmsEnabled && sms && !missingBanks
        masterEnabled && (fromApps || fromSms)
    }
}

internal fun CaptureStatus.runtimePermission(request: CapturePermissionRequest) = when (request) {
    CapturePermissionRequest.NOTIFICATION_ACCESS -> null

    CapturePermissionRequest.RECEIVE_SMS -> Manifest.permission.RECEIVE_SMS.takeUnless { sms }

    CapturePermissionRequest.READ_SMS -> Manifest.permission.READ_SMS.takeUnless { readSms }

    CapturePermissionRequest.POST_NOTIFICATIONS ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !post) {
            Manifest.permission.POST_NOTIFICATIONS
        } else {
            null
        }
}

internal fun CaptureStatus?.summary(config: AutoCaptureConfig) = when {
    !config.masterEnabled -> R.string.capture_paused
    this == null -> R.string.capture_checking_status
    reconnecting -> R.string.capture_reconnecting
    ready(config) -> R.string.capture_ready
    else -> R.string.capture_not_ready
}

internal fun CaptureStatus?.listenerWarning(config: AutoCaptureConfig): Int? = when {
    this == null || !config.masterEnabled || !config.notificationListenerEnabled -> null
    reconnecting || listener -> null
    access -> R.string.capture_disconnected
    else -> R.string.capture_no_access
}

internal val AutoCaptureConfig.missingBanks
    get() = bankSmsEnabled && selectedBankCodes.isEmpty() && customSmsSenders.isEmpty()

internal object CaptureStatusChecker {
    fun read(context: Context): CaptureStatus {
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val service = ComponentName(context, BillNotificationListenerService::class.java)
        fun granted(permission: String) =
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return CaptureStatus(
            manager.isNotificationListenerAccessGranted(service),
            BillNotificationListenerService.connected.value,
            granted(Manifest.permission.RECEIVE_SMS),
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                granted(Manifest.permission.POST_NOTIFICATIONS),
            manager.areNotificationsEnabled(),
            manager.getNotificationChannel(CaptureAlertNotifier.CHANNEL)?.importance !=
                NotificationManager.IMPORTANCE_NONE,
            runCatching {
                context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false),
            readSms = granted(Manifest.permission.READ_SMS)
        )
    }
}
