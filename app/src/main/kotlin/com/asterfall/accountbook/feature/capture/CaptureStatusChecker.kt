package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig

// 仅隐藏主动同步界面，实时页面监听仍共用授权与连接状态。
internal const val SHOW_BILL_SYNC = false

internal enum class ListenerConnectionState(val label: Int) {
    NO_ACCESS(R.string.capture_unauthorized),
    CONNECTING(R.string.capture_connecting),
    CONNECTED(R.string.capture_connected),
    RECONNECTING(R.string.capture_reconnecting),
    ERROR_CHECK_SETTINGS(R.string.capture_connection_error)
}

internal data class CaptureStatus(
    val access: Boolean,
    val connected: Boolean,
    val sms: Boolean,
    val post: Boolean,
    val notifications: Boolean,
    val channel: Boolean = true,
    val ignoringBattery: Boolean = true,
    val phase: RebindPhase = RebindPhase.IDLE,
    val readSms: Boolean = false,
    val accessibilityAccess: Boolean = false,
    val accessibilityConnected: Boolean = false
) {
    val alerts get() = post && notifications && channel
    val listener get() = access && connected
    val connectionState: ListenerConnectionState
        get() = when {
            !access -> ListenerConnectionState.NO_ACCESS
            connected -> ListenerConnectionState.CONNECTED
            phase == RebindPhase.CONNECTING -> ListenerConnectionState.CONNECTING
            phase == RebindPhase.RECONNECTING -> ListenerConnectionState.RECONNECTING
            else -> ListenerConnectionState.ERROR_CHECK_SETTINGS
        }

    fun billSyncReady(config: AutoCaptureConfig) =
        config.billSyncEnabled && accessibilityAccess && accessibilityConnected

    fun realtimeReady(config: AutoCaptureConfig): Boolean = with(config) {
        val apps =
            wechatNotificationEnabled || alipayNotificationEnabled || bankAppNotificationEnabled ||
                bankSmsNotificationEnabled
        val fromApps = notificationListenerEnabled && listener && apps
        val fromSms = bankSmsEnabled && sms && !missingBanks
        val fromPage = (wechatAccessibilityEnabled || alipayAccessibilityEnabled) &&
            billSyncReady(config)
        masterEnabled && (fromApps || fromSms || fromPage)
    }
}

internal fun CaptureStatus.runtimePermission(request: CapturePermissionRequest) = when (request) {
    CapturePermissionRequest.NOTIFICATION_ACCESS -> null

    CapturePermissionRequest.ACCESSIBILITY -> null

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

    realtimeReady(config) -> R.string.capture_ready

    SHOW_BILL_SYNC && billSyncReady(config) -> R.string.capture_sync_ready

    config.notificationListenerEnabled && connectionState == ListenerConnectionState.CONNECTING ->
        R.string.capture_connecting

    config.notificationListenerEnabled && connectionState == ListenerConnectionState.RECONNECTING ->
        R.string.capture_reconnecting

    else -> R.string.capture_not_ready
}

internal fun CaptureStatus?.listenerWarning(config: AutoCaptureConfig): Int? = when {
    this == null || !config.masterEnabled || !config.notificationListenerEnabled -> null
    !access -> R.string.capture_no_access
    connectionState != ListenerConnectionState.ERROR_CHECK_SETTINGS -> null
    phase == RebindPhase.COOLDOWN -> R.string.capture_cooldown
    else -> R.string.capture_disconnected
}

internal val AutoCaptureConfig.missingBanks
    get() = bankSmsEnabled && selectedBankCodes.isEmpty() && customSmsSenders.isEmpty()

internal fun Context.accessibilityAccess(): Boolean = try {
    val component = ComponentName(this, BillAccessibilityService::class.java)
    Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
} catch (_: SecurityException) {
    false
}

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
            readSms = granted(Manifest.permission.READ_SMS),
            accessibilityAccess = context.accessibilityAccess(),
            accessibilityConnected = BillAccessibilityService.connected.value
        )
    }
}
