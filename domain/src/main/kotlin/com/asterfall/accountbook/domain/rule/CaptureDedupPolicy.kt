package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.DedupDecision
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.conflictsWith

object CaptureDedupPolicy {
    const val WINDOW_MILLIS = 60_000L

    // 同通道事件重放、可靠标识、精确户名依次判定；弱证据必须唯一。
    fun decide(
        current: ParsedCapture,
        exactFingerprintMatched: Boolean,
        candidates: List<DedupCandidate>
    ): DedupDecision {
        val compatible = candidates.filter { it.compatible(current) }
        if (exactFingerprintMatched && compatible.any { current.channel in it.mergedChannels }) {
            return DedupDecision.SkipDuplicate
        }
        val presentation = compatible.find { it.samePresentation(current) }
        // 同页补全可能同时证明另一条银行记录就是这笔交易，不能只升级页面快照。
        val reference = compatible.find {
            it != presentation && it.sameReference(current) &&
                !it.tradeRefs.conflictsWith(presentation?.tradeRefs.orEmpty())
        }
        val match = presentation ?: reference
            ?: current.findMergeTarget(compatible.filter { current.channel !in it.mergedChannels })
        return when {
            presentation != null && reference != null &&
                current.channel == CaptureChannel.ALIPAY_ACCESSIBILITY_V2 ->
                DedupDecision.Consolidate(presentation, reference)

            match == null -> DedupDecision.InsertNew

            !match.hasMerchantName && current.hasMerchantName -> DedupDecision.UpgradeMerchant(
                match
            )

            else -> DedupDecision.MergeSkip(match)
        }
    }

    fun matchesUndone(current: ParsedCapture, candidate: DedupCandidate): Boolean =
        decide(current, false, listOf(candidate)) is DedupDecision.Merge

    private fun DedupCandidate.compatible(current: ParsedCapture): Boolean {
        if (isRefund != current.isRefund || tradeRefs.conflictsWith(current.tradeRefs)) return false
        val at = current.timestampMillis
        val samePage = current.channel == CaptureChannel.ALIPAY_ACCESSIBILITY_V2 &&
            samePresentation(current)
        return type == current.type && amountFen == current.amountFen &&
            (samePage || capturedAt in (at - WINDOW_MILLIS)..(at + WINDOW_MILLIS)) &&
            accepts(current)
    }

    private fun DedupCandidate.isProxyFor(target: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(target)

    private fun ParsedCapture.findMergeTarget(eligible: List<DedupCandidate>): DedupCandidate? {
        // 退款不能只凭原订单、同额或户名配对。双通道已核对银行/短号，另核验正文并一对一认领。
        if (isRefund) {
            return eligible.filter { it.isSmsPair(channel) && refundSmsKey in it.eventKeys }
                .minByOrNull { kotlin.math.abs(it.capturedAt - timestampMillis) }
        }
        return eligible.find { sameMerchant(it) } ?: eligible.singleOrNull { candidate ->
            val unnamed = !hasMerchantName || !candidate.hasMerchantName
            candidate.isProxyFor(channel) ||
                candidate.mergedChannels.any { isProxyForChannel(it) } ||
                (unnamed && candidate.sameProvider(channel)) ||
                candidate.isSmsPair(channel) || sameUnnamedBank(candidate)
        }
    }

    private fun DedupCandidate.sameProvider(source: CaptureChannel) =
        source.role == CaptureSourceRole.PAYMENT_APP &&
            mergedChannels.any { it.provider == source.provider }

    private fun DedupCandidate.accepts(current: ParsedCapture): Boolean {
        val source = current.channel
        if (isSmsPair(source) && source !in mergedChannels) return sameSmsPair(current)
        return source.role != CaptureSourceRole.PAYMENT_APP || mergedChannels.none {
            it.role == CaptureSourceRole.PAYMENT_APP && it.provider != source.provider
        }
    }

    private fun ParsedCapture.isProxyForChannel(other: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(other)

    private fun ProxyTarget.matches(channel: CaptureChannel) = when (this) {
        ProxyTarget.WECHAT, ProxyTarget.ALIPAY -> channel.provider == this
        ProxyTarget.GENERIC -> channel.role == CaptureSourceRole.PAYMENT_APP
        ProxyTarget.NONE -> false
    }
}

private fun ParsedCapture.sameMerchant(other: DedupCandidate) =
    hasMerchantName && other.hasMerchantName && normalizedName == other.normalizedName

// 同一原订单可能发生多次部分退款，不能把原订单号当退款流水。
private fun DedupCandidate.sameReference(current: ParsedCapture) =
    tradeRefs.any { it in current.tradeRefs && (!isRefund || it.kind == TradeRefKind.REFUND_NO) }

private fun ParsedCapture.sameUnnamedBank(other: DedupCandidate) =
    channel.role == CaptureSourceRole.BANK && other.channel.role == CaptureSourceRole.BANK &&
        !bankCode.isNullOrBlank() && bankCode == other.bankCode &&
        !hasMerchantName && !other.hasMerchantName

private fun DedupCandidate.isSmsPair(source: CaptureChannel) = when (source) {
    CaptureChannel.BANK_SMS -> CaptureChannel.BANK_SMS_NOTIFICATION in mergedChannels
    CaptureChannel.BANK_SMS_NOTIFICATION -> CaptureChannel.BANK_SMS in mergedChannels
    else -> false
}

private fun DedupCandidate.sameSmsPair(current: ParsedCapture): Boolean {
    if (hasMerchantName && current.hasMerchantName && !current.sameMerchant(this)) return false
    return if (bankCode == null && current.bankCode == null) {
        !senderKey.isNullOrBlank() && senderKey == current.senderKey
    } else {
        !bankCode.isNullOrBlank() && bankCode == current.bankCode
    }
}

private fun DedupCandidate.samePresentation(current: ParsedCapture) =
    current.channel in mergedChannels && current.stableEventKey in eventKeys
