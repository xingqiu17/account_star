package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import java.security.MessageDigest

fun AutoCaptureConfig.allowedSms(signal: RawCaptureSignal): RawCaptureSignal? {
    if (!bankSmsEnabled || (selectedBankCodes.isEmpty() && customSmsSenders.isEmpty())) return null
    val sender = BankCatalog.normalizeSender(signal.sourceKey)
    val code = BankCatalog.matchSms(signal.sourceKey, signal.body)?.code
    val custom = BankCatalog.isValidCustomSender(sender) &&
        customSmsSenders.any { BankCatalog.normalizeSender(it) == sender }
    return signal.copy(bankCode = code).takeIf { custom || code in selectedBankCodes }
}

// 仅作短信双通道的正文证据，不作为可独立消费的事件摘要。
internal fun RawCaptureSignal.refundSmsKey() = when (channel) {
    CaptureChannel.BANK_SMS, CaptureChannel.BANK_SMS_NOTIFICATION ->
        "refund-sms:${sha256(body.trim())}"

    else -> null
}

object CaptureCatchUpPolicy {
    const val CATCH_UP_WINDOW_MILLIS = 24 * 60 * 60 * 1000L
    const val SEEN_RETENTION_MILLIS = 2 * CATCH_UP_WINDOW_MILLIS
    const val MAX_CATCH_UP_SAVES_PER_SOURCE = 20
    const val MAX_SMS_SCAN_ROWS = 200
    private const val RECEIPT_SKEW = 10_000L

    fun cutoffMillis(now: Long, enabledSinceMillis: Long): Long? = if (enabledSinceMillis <=
        0
    ) {
        null
    } else {
        maxOf(enabledSinceMillis, now - CATCH_UP_WINDOW_MILLIS)
    }

    fun bodyWindow(date: Long) = (date - CaptureDedupPolicy.WINDOW_MILLIS)..(date + RECEIPT_SKEW)

    // 与收件箱查广播的区间互为逆关系，交换到达顺序不改变结果。
    fun inboxWindow(receivedAt: Long) =
        (receivedAt - RECEIPT_SKEW)..(receivedAt + CaptureDedupPolicy.WINDOW_MILLIS)

    fun smsEventKey(sender: String, timestampMillis: Long, body: String) =
        hash("SMS|${BankCatalog.normalizeSender(sender)}|$timestampMillis|${hash(body)}")

    fun inboxKey(id: Long, event: String) = hash("INBOX|$id|$event")

    fun smsBodySeenHash(sender: String, body: String) =
        hash("SMS_BODY|${BankCatalog.normalizeSender(sender)}|$body")

    // 补读认领按投递时间区分；无消息列表的重发只在普通 60 秒指纹窗口内匹配。
    fun identifyNotification(
        signal: RawCaptureSignal,
        key: String,
        messaging: Boolean
    ): RawCaptureSignal {
        val legacyNotificationSeenHash = if (messaging) {
            null
        } else {
            hash(notificationContent(signal, key))
        }
        return signal.copy(
            stableEventKey = notificationSeenHash(signal, key, messaging),
            notificationRepostKey = legacyNotificationSeenHash
        )
    }

    private fun notificationContent(signal: RawCaptureSignal, key: String) = with(signal) {
        "NOTIF|$sourceKey|$channel|$key|$title|$body"
    }

    fun notificationSeenHash(signal: RawCaptureSignal, key: String, messaging: Boolean) =
        with(signal) {
            if (messaging) {
                hash("MSG|$sourceKey|$channel|$timestampMillis|$body")
            } else {
                hash("${notificationContent(signal, key)}|$timestampMillis")
            }
        }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).toHexString()
}
