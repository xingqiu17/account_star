package com.asterfall.accountbook.domain.model

import com.asterfall.accountbook.domain.result.AppError
import java.time.LocalDate

enum class CaptureSourceRole { PAYMENT_APP, BANK }
enum class ProxyTarget { NONE, WECHAT, ALIPAY, GENERIC }

enum class CaptureSourceTransport { NOTIFICATION, DIRECT_SMS, ACCESSIBILITY, BILL_SYNC }

enum class CaptureChannel(
    val role: CaptureSourceRole,
    val provider: ProxyTarget = ProxyTarget.NONE,
    val transport: CaptureSourceTransport = CaptureSourceTransport.NOTIFICATION
) {
    WECHAT_NOTIFICATION(CaptureSourceRole.PAYMENT_APP, ProxyTarget.WECHAT),
    ALIPAY_NOTIFICATION(CaptureSourceRole.PAYMENT_APP, ProxyTarget.ALIPAY),
    BANK_APP_NOTIFICATION(CaptureSourceRole.BANK),
    BANK_SMS(CaptureSourceRole.BANK, transport = CaptureSourceTransport.DIRECT_SMS),
    BANK_SMS_NOTIFICATION(CaptureSourceRole.BANK),

    ALIPAY_ACCESSIBILITY_V2(
        CaptureSourceRole.PAYMENT_APP,
        ProxyTarget.ALIPAY,
        CaptureSourceTransport.ACCESSIBILITY
    ),
    WECHAT_ACCESSIBILITY_PAGE(
        CaptureSourceRole.PAYMENT_APP,
        ProxyTarget.WECHAT,
        CaptureSourceTransport.ACCESSIBILITY
    ),
    WECHAT_BILL_SYNC(
        CaptureSourceRole.PAYMENT_APP,
        ProxyTarget.WECHAT,
        CaptureSourceTransport.BILL_SYNC
    ),
    ALIPAY_BILL_SYNC(
        CaptureSourceRole.PAYMENT_APP,
        ProxyTarget.ALIPAY,
        CaptureSourceTransport.BILL_SYNC
    )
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
    val smsToggleGen: Long = 0,
    val accessibilityEnabled: Boolean = false,
    val wechatAccessibilityEnabled: Boolean = false,
    val alipayAccessibilityEnabled: Boolean = false
) {
    val billSyncEnabled get() = masterEnabled && accessibilityEnabled
    val wechatPageEnabled get() = billSyncEnabled && wechatAccessibilityEnabled
    val alipayPageEnabled get() = billSyncEnabled && alipayAccessibilityEnabled
    fun authorized(revision: Long?) =
        billSyncEnabled && (revision == null || sourceRevision == revision)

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

enum class TradeRefKind { TRADE_NO, ORDER_NO, REFUND_NO }

data class TradeRefDigest(val kind: TradeRefKind, val sha256: String) {
    init {
        require(digest.matches(sha256))
    }

    private companion object {
        val digest = Regex("[0-9a-f]{64}")
    }
}

fun Set<TradeRefDigest>.conflictsWith(other: Set<TradeRefDigest>) =
    any { ref -> other.any { it.kind == ref.kind && it != ref } }

data class StructuredCapture(
    val type: TransactionType,
    val amountFen: Long,
    val transactionDate: LocalDate,
    val merchantName: String?,
    val defaultName: String,
    val tradeRefs: Set<TradeRefDigest> = emptySet(),
    val isRefund: Boolean = false
) {
    override fun toString() = "StructuredCapture(type=$type)"
}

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
    val receivedAtMillis: Long? = null,
    val structured: StructuredCapture? = null,
    val tradeRefs: Set<TradeRefDigest> = emptySet(),
    val notificationRepostKey: String? = null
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
    val receivedAtMillis: Long = timestampMillis,
    val tradeRefs: Set<TradeRefDigest> = emptySet(),
    val isRefund: Boolean = false,
    val refundSmsKey: String? = null,
    val legacyNotificationKey: String? = null,
    val legacyExactFingerprint: String? = null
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
    val senderKey: String? = null,
    val tradeRefs: Set<TradeRefDigest> = emptySet(),
    val isRefund: Boolean = false
)

sealed interface DedupDecision {
    data object SkipDuplicate : DedupDecision
    sealed interface Merge : DedupDecision {
        val candidate: DedupCandidate
    }

    data class UpgradeMerchant(override val candidate: DedupCandidate) : Merge
    data class MergeSkip(override val candidate: DedupCandidate) : Merge
    data class ConsumeUndone(override val candidate: DedupCandidate) : Merge
    data class Consolidate(val page: DedupCandidate, val reference: DedupCandidate) : DedupDecision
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
