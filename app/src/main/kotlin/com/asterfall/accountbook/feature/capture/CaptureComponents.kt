package com.asterfall.accountbook.feature.capture

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms.Intents
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.rule.BankCatalog
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CaptureDependencies {
    fun repository(): AutoCaptureRepository
    fun settings(): AutoCaptureSettingsRepository
}

internal fun Context.captureDependencies() = EntryPointAccessors.fromApplication(
    applicationContext,
    CaptureDependencies::class.java
)

private val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal fun BroadcastReceiver.processAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    captureScope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

internal suspend fun Context.ingest(signal: RawCaptureSignal) {
    val dependencies = captureDependencies()
    val saved = dependencies.repository().ingest(signal) as? AutoCaptureOutcome.Saved ?: return
    if (dependencies.settings().currentConfig().captureAlertEnabled) {
        CaptureAlertNotifier.show(this, saved)
    }
}

class BillNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        connected.value = true
    }

    override fun onListenerDisconnected() {
        connected.value = false
        recoverListener()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        recoverListener()
    }

    private fun recoverListener() {
        val context = applicationContext
        captureScope.launch { CaptureKeepAlive.recover(context) }
    }

    override fun onDestroy() {
        connected.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        val excluded = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY
        if (pkg == packageName || sbn.notification.flags and excluded != 0) return
        val bank = BankCatalog.matchPackage(pkg)
        val channel = when {
            pkg == "com.tencent.mm" -> CaptureChannel.WECHAT_NOTIFICATION
            pkg == "com.eg.android.AlipayGphone" -> CaptureChannel.ALIPAY_NOTIFICATION
            bank != null -> CaptureChannel.BANK_APP_NOTIFICATION
            else -> return
        }
        val extras = sbn.notification.extras
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        val signal = RawCaptureSignal(
            channel,
            pkg,
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            body?.toString().orEmpty(),
            sbn.postTime,
            sbn.key,
            bank?.code
        )
        captureScope.launch { applicationContext.ingest(signal) }
    }

    internal companion object {
        val connected = MutableStateFlow(false)
    }
}

class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intents.SMS_RECEIVED_ACTION) return
        processAsync {
            val groups = Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull()
                .groupBy { it.originatingAddress }
            for ((sender, parts) in groups) {
                if (sender.isNullOrBlank()) continue
                val time = parts.first().timestampMillis
                val body = parts.joinToString("") { it.messageBody.orEmpty() }
                val key = "$sender#$time#${parts.size}#${body.length}"
                context.ingest(
                    RawCaptureSignal(CaptureChannel.BANK_SMS, sender, "", body, time, key)
                )
            }
        }
    }
}
