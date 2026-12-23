package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.view.accessibility.AccessibilityManager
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
    val accessibilityAccess: Boolean = false,
    val accessibilityConnected: Boolean = false
) {
    val alerts get() = post && notifications && channel
    val listener get() = access && connected
    val pages get() = accessibilityAccess && accessibilityConnected

    fun summary(config: AutoCaptureConfig) = when {
        !config.masterEnabled -> R.string.capture_paused
        ready(config) -> R.string.capture_ready
        else -> R.string.capture_not_ready
    }

    fun ready(config: AutoCaptureConfig): Boolean = with(config) {
        val apps =
            wechatNotificationEnabled || alipayNotificationEnabled || bankAppNotificationEnabled
        val fromApps = notificationListenerEnabled && listener && apps
        val fromSms = bankSmsEnabled && sms && !missingBanks
        val fromPages = accessibilityEnabled && pages &&
            (wechatAccessibilityEnabled || alipayAccessibilityEnabled)
        masterEnabled && (fromApps || fromSms || fromPages)
    }
}

internal val AutoCaptureConfig.missingBanks
    get() = bankSmsEnabled && selectedBankCodes.isEmpty() && customSmsSenders.isEmpty()

internal object CaptureStatusChecker {
    private fun pageAccess(context: Context): Boolean {
        val component = ComponentName(context, BillAccessibilityService::class.java)
        return context.getSystemService(AccessibilityManager::class.java)
            ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any { ComponentName.unflattenFromString(it.id) == component } == true
    }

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
            pageAccess(context),
            BillAccessibilityService.connected.value
        )
    }
}
