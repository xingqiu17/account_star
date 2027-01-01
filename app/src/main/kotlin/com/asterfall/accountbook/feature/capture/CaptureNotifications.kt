package com.asterfall.accountbook.feature.capture

import android.app.Notification
import android.content.Context
import android.provider.Telephony.Sms
import android.service.notification.StatusBarNotification
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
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

// InboxStyle 的正文常只有「[2条]」。只拆独立交易行，避免把同一笔的金额、状态和商户拆开。
private val movement = Regex(
    "(?:支付|付款|消费|收款|扣款|退款|转账)(?:成功|到账)|已(?:付款|支付|收款|转账)|" +
        "已向.+(?:支付|付款|转账)|[你您]有一笔.+元的(?:收入|支出)"
)
private val currency = Regex("[￥¥]\\s*\\d|\\d\\s*元")

internal fun walletLines(
    lines: Array<CharSequence>?,
    time: Long,
    cutoff: Long
): List<PostedMessage> {
    if (time < cutoff) return emptyList()
    val rows = lines.orEmpty().map { it.toString().trim() }.filter(String::isNotEmpty)
    return if (rows.all { movement.containsMatchIn(it) && currency.containsMatchIn(it) }) {
        rows.distinct().map { PostedMessage(it, time) }
    } else {
        emptyList()
    }
}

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
    val time = notification.`when`.takeIf { it > 0 } ?: sbn.postTime
    val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
    val expanded = if (messages == null && channel.role == CaptureSourceRole.PAYMENT_APP) {
        walletLines(lines, time, cutoff)
    } else {
        emptyList()
    }
    val selected = messagesSince(messages ?: expanded.takeIf { it.isNotEmpty() }, cutoff) {
        postedMessage(
            time,
            listOf(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequence(Notification.EXTRA_TEXT)
            ),
            lines,
            title.takeUnless { channel == CaptureChannel.BANK_SMS_NOTIFICATION }
        )
    }
    return selected.map { message ->
        val signal = RawCaptureSignal(
            channel,
            sbn.packageName,
            message.sender ?: title,
            message.body,
            message.time,
            catchUp = cursor,
            independentSender = message.sender != null
        )
        val identified =
            CaptureCatchUpPolicy.identifyNotification(signal, sbn.key, messages != null)
        // 无独立时间的折叠行可能随同一通知反复推送，不能用新的整组时间重复入账。
        if (expanded.size > 1) {
            identified.copy(stableEventKey = identified.notificationRepostKey)
        } else {
            identified
        }
    }
}
