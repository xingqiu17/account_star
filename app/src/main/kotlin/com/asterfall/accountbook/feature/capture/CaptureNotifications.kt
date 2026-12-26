package com.asterfall.accountbook.feature.capture

import android.app.Notification
import android.content.Context
import android.provider.Telephony.Sms
import android.service.notification.StatusBarNotification
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy

private val smsPackages = setOf(
    "com.android.mms", "com.android.messaging", "com.google.android.apps.messaging",
    "com.samsung.android.messaging", "com.huawei.message", "com.huawei.mms",
    "com.honor.message", "com.hihonor.message", "com.hihonor.mms", "com.honor.mms",
    "com.miui.mms", "com.xiaomi.mms", "com.oppo.mms", "com.coloros.mms", "com.heytap.mms",
    "com.oneplus.mms", "com.vivo.mms", "com.meizu.mms", "com.sonyericsson.conversations"
)

internal fun isSmsPackage(pkg: String, default: String?) = pkg == default || pkg in smsPackages

internal fun Context.notificationChannel(sbn: StatusBarNotification): CaptureChannel? {
    val pkg = sbn.packageName
    val excluded = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY
    return when {
        pkg == packageName || sbn.notification.flags and excluded != 0 -> null
        pkg == "com.tencent.mm" -> CaptureChannel.WECHAT_NOTIFICATION
        pkg == "com.eg.android.AlipayGphone" -> CaptureChannel.ALIPAY_NOTIFICATION
        BankCatalog.matchPackage(pkg) != null -> CaptureChannel.BANK_APP_NOTIFICATION
        isSmsPackage(pkg, Sms.getDefaultSmsPackage(this)) -> CaptureChannel.BANK_SMS_NOTIFICATION
        else -> null
    }
}

internal data class PostedMessage(val body: String, val time: Long, val sender: String? = null) {
    override fun toString() = "PostedMessage(time=$time)"
}

internal fun List<PostedMessage>.individualSenders() = if (any { it.sender != null }) {
    map { it.copy(sender = it.sender.orEmpty()) }
} else {
    this
}

internal fun postedMessage(
    time: Long,
    texts: List<CharSequence?>,
    lines: Array<CharSequence>?,
    standaloneTitle: CharSequence? = null
): PostedMessage? {
    val body = texts.firstOrNull { !it.isNullOrBlank() }
        ?: lines?.lastOrNull { it.isNotBlank() }
        ?: standaloneTitle?.takeIf { it.isNotBlank() }?.let { "" }
    return body?.let { PostedMessage(it.toString(), time) }
}

internal fun messagesSince(
    messages: List<PostedMessage>?,
    cutoff: Long,
    fallback: () -> PostedMessage?
): List<PostedMessage> = if (messages == null) {
    listOfNotNull(fallback()?.takeIf { it.time >= cutoff })
} else {
    messages.filter { it.time >= cutoff && it.body.isNotBlank() }.sortedBy { it.time }
}

internal fun List<RawCaptureSignal>.recentMessages(now: Long = System.currentTimeMillis()) =
    filter { it.timestampMillis >= now - CaptureCatchUpPolicy.CATCH_UP_WINDOW_MILLIS }

@Suppress("DEPRECATION")
internal fun extractNotificationMessages(
    sbn: StatusBarNotification,
    channel: CaptureChannel,
    cursor: CaptureCatchUpCursor
): List<RawCaptureSignal> {
    val cutoff = cursor.since[channel] ?: return emptyList()
    val notification = sbn.notification
    val extras = notification.extras
    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
    val messages = bundles?.takeIf { it.isNotEmpty() }?.let { entries ->
        Notification.MessagingStyle.Message.getMessagesFromBundleArray(entries).orEmpty()
            .map {
                val sender =
                    it.senderPerson?.name?.takeIf { name -> name.isNotBlank() } ?: it.sender
                PostedMessage(
                    it.text?.toString().orEmpty(),
                    it.timestamp,
                    sender?.toString()?.takeIf(String::isNotBlank)
                )
            }.individualSenders()
    }
    return messagesSince(messages, cutoff) {
        postedMessage(
            notification.`when`.takeIf { it > 0 } ?: sbn.postTime,
            listOf(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequence(Notification.EXTRA_TEXT)
            ),
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES),
            title.takeUnless { channel == CaptureChannel.BANK_SMS_NOTIFICATION }
        )
    }.map { message ->
        val signal = RawCaptureSignal(
            channel,
            sbn.packageName,
            message.sender ?: title,
            message.body,
            message.time,
            catchUp = cursor,
            independentSender = message.sender != null
        )
        val key = CaptureCatchUpPolicy.notificationSeenHash(signal, sbn.key, messages != null)
        signal.copy(stableEventKey = key)
    }
}
