package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.DedupDecision
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.conflictsWith
import kotlin.math.abs

object CaptureDedupPolicy {
    private const val MINUTE_MILLIS = 60_000L
    const val WINDOW_MILLIS = MINUTE_MILLIS

    private const val SYNC_WINDOW_MILLIS = 120_000L
    private const val BILL_CLOCK_SKEW_MILLIS = 5_000L

    fun windowMillis(a: CaptureChannel, b: CaptureChannel): Long =
        if (a.transport == CaptureSourceTransport.BILL_SYNC ||
            b.transport == CaptureSourceTransport.BILL_SYNC
        ) {
            SYNC_WINDOW_MILLIS
        } else {
            WINDOW_MILLIS
        }

    // 强证据优先；普通跨源匹配在同一时间范围内先查已提交记录，再唯一认领撤销记录。
    fun decide(
        current: ParsedCapture,
        exactFingerprintMatched: Boolean,
        candidates: List<DedupCandidate>,
        undone: List<DedupCandidate> = emptyList()
    ): DedupDecision {
        val committed = candidates.filter { it.compatible(current) }
        val revoked = undone.filter { it.compatible(current) }
        val compatible = committed + revoked
        if (exactFingerprintMatched && compatible.any { current.channel in it.mergedChannels }) {
            return DedupDecision.SkipDuplicate
        }
        val presentation = compatible.find { it.samePresentation(current) }
        // 同页补全可能同时证明另一条银行记录就是这笔交易，不能只升级页面快照。
        val reference = compatible.find {
            it != presentation && it.sameReference(current) &&
                !it.tradeRefs.conflictsWith(presentation?.tradeRefs.orEmpty())
        }
        val match = presentation ?: reference ?: current.claim(committed, revoked)
        val consolidate = current.channel.transport == CaptureSourceTransport.ACCESSIBILITY
        return when {
            match == null -> DedupDecision.InsertNew

            consolidate && presentation != null && reference != null ->
                DedupDecision.Consolidate(presentation, reference)

            match in revoked -> DedupDecision.ConsumeUndone(match)

            else -> current.merge(match)
        }
    }

    fun matchesUndone(current: ParsedCapture, candidate: DedupCandidate): Boolean =
        decide(current, false, emptyList(), listOf(candidate)) is DedupDecision.ConsumeUndone

    private fun DedupCandidate.compatible(current: ParsedCapture): Boolean {
        if (isRefund != current.isRefund || tradeRefs.conflictsWith(current.tradeRefs)) return false
        val at = current.timestampMillis
        val window = windowMillis(channel, current.channel)
        val samePage = current.channel.transport == CaptureSourceTransport.ACCESSIBILITY &&
            samePresentation(current)
        return type == current.type && amountFen == current.amountFen &&
            (samePage || capturedAt in (at - window)..(at + window)) &&
            accepts(current)
    }

    private fun DedupCandidate.isProxyFor(target: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(target)

    private fun ParsedCapture.claim(
        committed: List<DedupCandidate>,
        revoked: List<DedupCandidate>
    ): DedupCandidate? {
        fun select(records: List<DedupCandidate>, uniqueOnly: Boolean): DedupCandidate? {
            val eligible = records.filter { channel !in it.mergedChannels }
            val preferred = eligible.filter {
                if (isRefund) it.smsClaim(this) else sameMerchant(it)
            }
            return when {
                preferred.isEmpty() -> eligible.singleOrNull { matchesSource(it) }
                uniqueOnly -> preferred.singleOrNull()
                isRefund -> preferred.minByOrNull { abs(timestampMillis - it.capturedAt) }
                else -> preferred.first()
            }
        }
        if (channel.transport != CaptureSourceTransport.BILL_SYNC) {
            return select(committed, uniqueOnly = false) ?: select(revoked, uniqueOnly = true)
        }
        // 账单只精确到分钟，不能让邻分钟的已入账通知抢占本分钟的撤销。
        val minute = timestampMillis / MINUTE_MILLIS
        fun sameMinute(record: DedupCandidate) = record.capturedAt / MINUTE_MILLIS == minute
        val eligible = revoked.filter { it.capturedAt >= timestampMillis - BILL_CLOCK_SKEW_MILLIS }
        return select(committed.filter(::sameMinute), uniqueOnly = false)
            ?: select(eligible.filter(::sameMinute), uniqueOnly = true)
            ?: select(committed, uniqueOnly = false)
            ?: select(eligible, uniqueOnly = true)
    }

    private fun ParsedCapture.matchesSource(candidate: DedupCandidate): Boolean {
        if (isRefund) return candidate.sameProvider(channel) && refundMerchantMatches(candidate)
        val unnamed = !hasMerchantName || !candidate.hasMerchantName
        return candidate.isProxyFor(channel) ||
            candidate.mergedChannels.any { isProxyForChannel(it) } ||
            (unnamed && candidate.sameProvider(channel)) ||
            candidate.isSmsPair(channel) || sameUnnamedBank(candidate)
    }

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

private fun ParsedCapture.merge(match: DedupCandidate) =
    if (hasMerchantName && !match.hasMerchantName) {
        DedupDecision.UpgradeMerchant(match)
    } else {
        DedupDecision.MergeSkip(match)
    }

private fun DedupCandidate.sameProvider(source: CaptureChannel) =
    source.role == CaptureSourceRole.PAYMENT_APP &&
        mergedChannels.any { it.provider == source.provider }

private fun DedupCandidate.smsClaim(current: ParsedCapture) =
    current.channel !in mergedChannels && isSmsPair(current.channel) &&
        (!isRefund || current.refundSmsKey in eventKeys)

private fun ParsedCapture.refundMerchantMatches(other: DedupCandidate): Boolean {
    val current = NameRules.refundMerchant(normalizedName).takeIf { hasMerchantName }
    val previous = NameRules.refundMerchant(other.normalizedName).takeIf { other.hasMerchantName }
    return current.isNullOrEmpty() || previous.isNullOrEmpty() || current == previous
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
