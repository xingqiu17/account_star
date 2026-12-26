package com.asterfall.accountbook.feature.capture

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms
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

internal val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        connected.value = true
        val pkg = sbn.packageName
        val excluded = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY
        if (pkg == packageName || sbn.notification.flags and excluded != 0) return
        val signal = signal(sbn) ?: return
        captureScope.launch { applicationContext.ingest(signal) }
    }

    private fun signal(sbn: StatusBarNotification): RawCaptureSignal? {
        val pkg = sbn.packageName
        val bank = BankCatalog.matchPackage(pkg)
        val channel = when {
            pkg == "com.tencent.mm" -> CaptureChannel.WECHAT_NOTIFICATION

            pkg == "com.eg.android.AlipayGphone" -> CaptureChannel.ALIPAY_NOTIFICATION

            bank != null -> CaptureChannel.BANK_APP_NOTIFICATION

            isSmsPackage(pkg, Sms.getDefaultSmsPackage(this)) ->
                CaptureChannel.BANK_SMS_NOTIFICATION

            else -> return null
        }
        val notification = sbn.notification
        val sms = channel == CaptureChannel.BANK_SMS_NOTIFICATION
        val extras = notification.extras
        val time = notification.`when`.takeIf { sms && it > 0 } ?: sbn.postTime
        return notification.message(time, sms)?.let { message ->
            RawCaptureSignal(
                channel,
                pkg,
                extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
                message.body,
                message.time,
                if (sms) message.key else sbn.key,
                bank?.code
            )
        }
    }

    internal companion object {
        val connected = MutableStateFlow(false)
    }
}

private val smsPackages = setOf(
    "com.android.mms", "com.android.messaging", "com.google.android.apps.messaging",
    "com.samsung.android.messaging", "com.huawei.message", "com.huawei.mms",
    "com.honor.message", "com.hihonor.message", "com.hihonor.mms", "com.honor.mms",
    "com.miui.mms", "com.xiaomi.mms", "com.oppo.mms", "com.coloros.mms", "com.heytap.mms",
    "com.oneplus.mms", "com.vivo.mms", "com.meizu.mms", "com.sonyericsson.conversations"
)

internal fun isSmsPackage(pkg: String, default: String?) = pkg == default || pkg in smsPackages

internal data class PostedMessage(val body: String, val time: Long) {
    val key get() = "$time#${body.length}"
}

private const val MESSAGE_WINDOW = 60_000L

internal fun postedMessage(
    time: Long,
    messages: List<PostedMessage>,
    texts: List<CharSequence?>,
    lines: Array<CharSequence>?,
    standaloneTitle: CharSequence? = null
): PostedMessage? {
    val last = messages.lastOrNull { it.body.isNotBlank() }
    if (last != null) {
        // 历史消息不能回退到同一通知中的摘要再次入账。
        return last.takeIf { it.time in (time - MESSAGE_WINDOW)..(time + MESSAGE_WINDOW) }
    }
    val body = texts.firstOrNull { !it.isNullOrBlank() }
        ?: lines?.lastOrNull { it.isNotBlank() }
        ?: standaloneTitle?.takeIf { it.isNotBlank() }?.let { "" }
    return body?.let { PostedMessage(it.toString(), time) }
}

@Suppress("DEPRECATION")
private fun Notification.message(time: Long, sms: Boolean): PostedMessage? {
    val messages = if (sms) extras.getParcelableArray(Notification.EXTRA_MESSAGES) else null
    return postedMessage(
        time,
        messages?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }
            .orEmpty().map { PostedMessage(it.text?.toString().orEmpty(), it.timestamp) },
        listOf(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            extras.getCharSequence(Notification.EXTRA_TEXT)
        ),
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES),
        if (sms) null else extras.getCharSequence(Notification.EXTRA_TITLE)
    )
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
