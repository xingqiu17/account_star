package com.asterfall.accountbook.feature.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.asterfall.accountbook.MainActivity
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.navigation.EXTRA_CAPTURE_EVENT_ID
import com.asterfall.accountbook.navigation.EXTRA_CAPTURE_TOKEN
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val EXTRA_NOTIFICATION_ID = "notification_id"
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

internal object CaptureAlertNotifier {
    const val CHANNEL = "capture"

    @SuppressLint("MissingPermission")
    fun show(context: Context, saved: AutoCaptureOutcome.Saved) {
        if (!CaptureStatusChecker.read(context).alerts) return
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val title = context.getString(R.string.capture_alert)
        val id = saved.captureEventId.hashCode()
        val type = if (saved.type == TransactionType.INCOME) R.string.income else R.string.expense
        val text = context.getString(
            R.string.capture_saved,
            context.getString(type),
            AmountRules.display(saved.amountFen)
        )
        val edit = Intent(context, MainActivity::class.java).setIdentifier(saved.captureEventId)
            .putExtra(EXTRA_CAPTURE_EVENT_ID, saved.captureEventId)
            .putExtra(EXTRA_CAPTURE_TOKEN, saved.editToken)
        val undo = Intent(
            context,
            CaptureUndoReceiver::class.java
        ).setIdentifier(saved.captureEventId)
            .putExtra(EXTRA_CAPTURE_EVENT_ID, saved.captureEventId)
            .putExtra(EXTRA_NOTIFICATION_ID, id)
        val action = Notification.Action.Builder(
            null,
            context.getString(R.string.capture_undo),
            PendingIntent.getBroadcast(context, id, undo, FLAGS)
        ).build()
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_book_star_mono).setContentTitle(title).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(context, id, edit, FLAGS))
            .setAutoCancel(true).setOnlyAlertOnce(true).addAction(action).build()
        try {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW)
            )
            manager.notify(saved.captureEventId, id, notification)
        } catch (_: SecurityException) {
            // 检查后权限被撤回，不影响已经完成的入账。
        }
    }
}

class CaptureUndoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = intent.getStringExtra(EXTRA_CAPTURE_EVENT_ID) ?: return
        val id = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        processAsync {
            val result = context.captureDependencies().repository().undoCaptured(event)
            context.getSystemService(NotificationManager::class.java)?.cancel(event, id)
            val message = when (result) {
                UndoCaptureResult.Undone -> R.string.capture_undone
                UndoCaptureResult.AlreadyEdited -> R.string.capture_edited
                else -> null
            }
            if (message != null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
