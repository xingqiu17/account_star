package com.asterfall.accountbook.domain.model

import com.asterfall.accountbook.domain.result.AppError
import java.time.LocalDate

enum class CaptureSourceRole { PAYMENT_APP, BANK }
enum class ProxyTarget { NONE, WECHAT, ALIPAY, GENERIC }

enum class CaptureChannel(
    val role: CaptureSourceRole,
    val provider: ProxyTarget = ProxyTarget.NONE
) {
    WECHAT_NOTIFICATION(CaptureSourceRole.PAYMENT_APP, ProxyTarget.WECHAT),
    ALIPAY_NOTIFICATION(CaptureSourceRole.PAYMENT_APP, ProxyTarget.ALIPAY),
    BANK_APP_NOTIFICATION(CaptureSourceRole.BANK),
    BANK_SMS(CaptureSourceRole.BANK),
    BANK_SMS_NOTIFICATION(CaptureSourceRole.BANK)
}

data class AutoCaptureConfig(
    val masterEnabled: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val wechatNotificationEnabled: Boolean = false,
    val alipayNotificationEnabled: Boolean = false,
    val bankAppNotificationEnabled: Boolean = false,
    val bankSmsEnabled: Boolean = false,
    val selectedBankCodes: Set<String> = emptySet(),
    val customSmsSenders: Set<String> = emptySet(),
    val captureAlertEnabled: Boolean = false,
    val keepAliveEnabled: Boolean = false,
    val bankSmsNotificationEnabled: Boolean = false,
    val sourceRevision: Long = 0,
    val sourceSince: Map<CaptureChannel, Long> = emptyMap(),
    val smsToggleGen: Long = 0
) {
    val hasSmsSource get() = bankSmsEnabled || bankSmsNotificationEnabled
    val shouldKeepAlive get() = masterEnabled && notificationListenerEnabled && keepAliveEnabled
}

data class BankPreset(
    val code: String,
    val displayName: String,
    val smsPrefixes: Set<String>,
    val smsSignatures: Set<String>,
    val packageNames: Set<String>,
    val shortName: String
)

// 仅在内存中流转，不生成包含短信或通知正文的 toString。
data class RawCaptureSignal(
    val channel: CaptureChannel,
    val sourceKey: String,
    val title: String,
    val body: String,
    val timestampMillis: Long,
    val stableEventKey: String? = null,
    val bankCode: String? = null,
    val catchUp: CaptureCatchUpCursor? = null,
    val fallbackSmsDate: Boolean = false,
    val independentSender: Boolean = false,
    val receivedAtMillis: Long? = null
) {
    override fun toString() = "RawCaptureSignal(channel=$channel)"
}

data class ParsedCapture(
    val type: TransactionType,
    val amountFen: Long,
    val transactionDate: LocalDate,
    val name: String,
    val normalizedName: String,
    val hasMerchantName: Boolean,
    val isThirdPartyProxy: Boolean,
    val proxyTarget: ProxyTarget,
    val channel: CaptureChannel,
    val bankCode: String?,
    val exactFingerprint: String,
    val timestampMillis: Long,
    val stableEventKey: String? = null,
    val senderKey: String? = null,
    val receivedAtMillis: Long = timestampMillis
)

data class DedupCandidate(
    val captureEventId: String,
    val capturedAt: Long,
    val type: TransactionType,
    val amountFen: Long,
    val channel: CaptureChannel,
    val bankCode: String?,
    val normalizedName: String,
    val hasMerchantName: Boolean,
    val isThirdPartyProxy: Boolean,
    val proxyTarget: ProxyTarget,
    val mergedChannels: Set<CaptureChannel> = setOf(channel),
    val eventKeys: Set<String> = emptySet(),
    val senderKey: String? = null
)

sealed interface DedupDecision {
    data object SkipDuplicate : DedupDecision
    sealed interface Merge : DedupDecision {
        val candidate: DedupCandidate
    }

    data class UpgradeMerchant(override val candidate: DedupCandidate) : Merge
    data class MergeSkip(override val candidate: DedupCandidate) : Merge
    data class ConsumeUndone(override val candidate: DedupCandidate) : Merge
    data object InsertNew : DedupDecision
}

sealed interface AutoCaptureOutcome {
    data class Saved(
        val captureEventId: String,
        val transactionId: Long,
        val type: TransactionType,
        val amountFen: Long,
        val name: String,
        val upgradedExisting: Boolean,
        val editToken: String
    ) : AutoCaptureOutcome

    data object DuplicateSkipped : AutoCaptureOutcome
    data object Ignored : AutoCaptureOutcome
    data class Failed(val error: AppError) : AutoCaptureOutcome
}

sealed interface UndoCaptureResult {
    data object Undone : UndoCaptureResult
    data object AlreadyEdited : UndoCaptureResult
    data object AlreadyRemoved : UndoCaptureResult
    data class Failed(val error: AppError) : UndoCaptureResult
}
