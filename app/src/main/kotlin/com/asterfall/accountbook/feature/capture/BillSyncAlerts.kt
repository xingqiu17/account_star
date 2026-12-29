package com.asterfall.accountbook.feature.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.BillSyncProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

internal fun SyncProgress.message(context: Context): String {
    if (stage == SyncStage.RUNNING) {
        val label = if (provider == BillSyncProvider.WECHAT) {
            R.string.bill_sync_wechat
        } else {
            R.string.bill_sync_alipay
        }
        return context.getString(R.string.bill_sync_running, context.getString(label), pages, saved)
    }
    val title = when (stage) {
        SyncStage.COMPLETE -> R.string.bill_sync_finished
        SyncStage.STOPPED -> R.string.bill_sync_stopped
        SyncStage.TIMEOUT -> R.string.bill_sync_timeout
        SyncStage.PARTIAL -> R.string.bill_sync_partial
        else -> R.string.bill_sync_preparing
    }
    val label = context.getString(title)
    return if (busy) {
        label
    } else {
        context.getString(
            R.string.bill_sync_summary,
            label,
            saved,
            duplicates,
            failed
        )
    }
}

internal class BillSyncAlerts @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun show(id: String, progress: SyncProgress) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val title = context.getString(R.string.bill_sync_title)
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_book_star_mono).setContentTitle(title)
            .setOnlyAlertOnce(true).setOngoing(progress.busy).setAutoCancel(!progress.busy)
        if (progress.busy) {
            val intent = Intent(context, BillSyncStopReceiver::class.java).setIdentifier(id)
            val stop = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            val label = context.getString(R.string.bill_sync_stop)
            builder.setContentText(label).setContentIntent(stop).setTimeoutAfter(STOP_TIMEOUT)
                .addAction(Notification.Action.Builder(null, label, stop).build())
        } else {
            val text = progress.message(context)
            builder.setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
        }
        try {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW)
            )
            manager.notify(CHANNEL, 0, builder.build())
        } catch (_: SecurityException) {
            // 授权可随时撤回，页面结果不依赖通知。
        }
    }

    private companion object {
        const val CHANNEL = "bill_sync"
        const val STOP_TIMEOUT = 185_000L
    }
}

class BillSyncStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.identifier?.let { context.captureDependencies().billSync().stop(it) }
    }
}
