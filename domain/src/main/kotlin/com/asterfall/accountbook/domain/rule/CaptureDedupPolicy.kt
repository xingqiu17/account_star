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
        val eligible = candidates.filter { it.eligibleFor(current) }
        val proxy = eligible.find { it.isProxyFor(current.channel) }
        return if (proxy != null && current.hasMerchantName) {
            DedupDecision.UpgradeMerchant(proxy)
        } else {
            val match = proxy ?: current.findMergeTarget(eligible)
            match?.let { DedupDecision.MergeSkip(it) } ?: DedupDecision.InsertNew
        }
    }

    private fun DedupCandidate.eligibleFor(current: ParsedCapture): Boolean {
        val at = current.timestampMillis
        return type == current.type && amountFen == current.amountFen &&
            capturedAt in (at - WINDOW_MILLIS)..(at + WINDOW_MILLIS) &&
            current.channel !in mergedChannels && accepts(current.channel)
    }

    private fun DedupCandidate.isProxyFor(target: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(target)

    private fun ParsedCapture.findMergeTarget(eligible: List<DedupCandidate>) =
        eligible.find { candidate -> candidate.mergedChannels.any { isProxyForChannel(it) } }
            ?: eligible.find { sameMerchant(it) }
            ?: eligible.find { sameUnnamedBank(it) }

    private fun DedupCandidate.accepts(source: CaptureChannel) =
        source.role != CaptureSourceRole.PAYMENT_APP ||
            mergedChannels.none { it.role == CaptureSourceRole.PAYMENT_APP }

    private fun ParsedCapture.isProxyForChannel(other: CaptureChannel) =
        channel.role == CaptureSourceRole.BANK && isThirdPartyProxy && proxyTarget.matches(other)

    private fun ProxyTarget.matches(channel: CaptureChannel) = when (this) {
        ProxyTarget.WECHAT -> channel == CaptureChannel.WECHAT_NOTIFICATION
        ProxyTarget.ALIPAY -> channel == CaptureChannel.ALIPAY_NOTIFICATION
        ProxyTarget.GENERIC -> channel.role == CaptureSourceRole.PAYMENT_APP
        ProxyTarget.NONE -> false
    }

    private fun ParsedCapture.sameMerchant(other: DedupCandidate) =
        hasMerchantName && other.hasMerchantName && normalizedName == other.normalizedName

    private fun ParsedCapture.sameUnnamedBank(other: DedupCandidate) =
        channel.role == CaptureSourceRole.BANK && other.channel.role == CaptureSourceRole.BANK &&
            !bankCode.isNullOrBlank() && bankCode == other.bankCode &&
            !hasMerchantName && !other.hasMerchantName
}
