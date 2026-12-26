package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceRole
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.DedupDecision
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget

object CaptureDedupPolicy {
    const val WINDOW_MILLIS = 60_000L

    // 仓储仅传入已提交记录，按 capturedAt 降序传入；规则优先，同行取最新一笔。
    fun decide(
        current: ParsedCapture,
        exactFingerprintMatched: Boolean,
        candidates: List<DedupCandidate>
    ): DedupDecision {
        if (exactFingerprintMatched) return DedupDecision.SkipDuplicate
        val samePage = candidates.find { it.samePresentation(current, WINDOW_MILLIS) }
        val match = samePage ?: run {
            val eligible = candidates.filter { it.eligibleFor(current) }
            eligible.find { it.isProxyFor(current.channel) } ?: current.findMergeTarget(eligible)
        }
        return when {
            match == null -> DedupDecision.InsertNew

            !match.hasMerchantName && current.hasMerchantName -> DedupDecision.UpgradeMerchant(
                match
            )

            else -> DedupDecision.MergeSkip(match)
        }
    }

    fun matchesUndone(current: ParsedCapture, candidate: DedupCandidate): Boolean =
        candidate.eligibleFor(current) && (
            candidate.isProxyFor(current.channel) ||
                current.findMergeTarget(listOf(candidate)) != null
            )

    private fun DedupCandidate.eligibleFor(current: ParsedCapture): Boolean {
        val at = current.timestampMillis
        return type == current.type && amountFen == current.amountFen &&
            capturedAt in (at - WINDOW_MILLIS)..(at + WINDOW_MILLIS) &&
            current.channel !in mergedChannels && accepts(current.channel) &&
            (!isSmsPair(current.channel) || sameSmsPair(current))
    }

    private fun DedupCandidate.isProxyFor(target: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(target)

    private fun ParsedCapture.findMergeTarget(eligible: List<DedupCandidate>) =
        eligible.find { candidate -> candidate.mergedChannels.any { isProxyForChannel(it) } }
            ?: eligible.find { sameMerchant(it) }
            ?: eligible.find {
                (!hasMerchantName || !it.hasMerchantName) && it.sameProvider(channel)
            }
            ?: eligible.find { it.isSmsPair(channel) || sameUnnamedBank(it) }

    private fun DedupCandidate.sameProvider(source: CaptureChannel) =
        source.role == CaptureSourceRole.PAYMENT_APP &&
            mergedChannels.any { it.provider == source.provider }

    private fun DedupCandidate.accepts(source: CaptureChannel) =
        source.role != CaptureSourceRole.PAYMENT_APP ||
            mergedChannels.none {
                it.role == CaptureSourceRole.PAYMENT_APP &&
                    it.provider != source.provider
            }

    private fun ParsedCapture.isProxyForChannel(other: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(other)

    private fun ProxyTarget.matches(channel: CaptureChannel) = when (this) {
        ProxyTarget.WECHAT, ProxyTarget.ALIPAY -> channel.provider == this
        ProxyTarget.GENERIC -> channel.role == CaptureSourceRole.PAYMENT_APP
        ProxyTarget.NONE -> false
    }

    private fun ParsedCapture.sameMerchant(other: DedupCandidate) =
        hasMerchantName && other.hasMerchantName && normalizedName == other.normalizedName
}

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
    if (hasMerchantName && current.hasMerchantName) return false
    return if (bankCode == null && current.bankCode == null) {
        !senderKey.isNullOrBlank() && senderKey == current.senderKey
    } else {
        !bankCode.isNullOrBlank() && bankCode == current.bankCode
    }
}

private fun DedupCandidate.samePresentation(current: ParsedCapture, window: Long): Boolean {
    val key = current.stableEventKey?.takeIf { it.isNotBlank() } ?: return false
    val at = current.timestampMillis
    return type == current.type && amountFen == current.amountFen &&
        capturedAt in (at - window)..(at + window) &&
        current.channel in mergedChannels && key in eventKeys
}
