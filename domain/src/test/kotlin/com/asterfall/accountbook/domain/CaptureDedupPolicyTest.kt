package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.DedupDecision.ConsumeUndone
import com.asterfall.accountbook.domain.model.DedupDecision.InsertNew
import com.asterfall.accountbook.domain.model.DedupDecision.MergeSkip
import com.asterfall.accountbook.domain.model.DedupDecision.SkipDuplicate
import com.asterfall.accountbook.domain.model.DedupDecision.UpgradeMerchant
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureDedupPolicyTest {
    @Test
    fun notificationUpdatesMergeOnlyWithTheSameStableKey() {
        val named = payment.copy(stableEventKey = "notif-1")
        val first = named.candidate().copy(hasMerchantName = false, eventKeys = setOf("notif-1"))
        assertEquals(UpgradeMerchant(first), CaptureDedupPolicy.decide(named, false, listOf(first)))
        val updated = first.copy(hasMerchantName = true)
        assertEquals(MergeSkip(updated), CaptureDedupPolicy.decide(named, false, listOf(updated)))
        val next = named.copy(stableEventKey = "notif-2")
        assertEquals(InsertNew, CaptureDedupPolicy.decide(next, false, listOf(updated)))
    }

    private val payment = ParsedCapture(
        TransactionType.EXPENSE, 100, LocalDate.of(2026, 1, 1), "Shop", "shop", true,
        false, ProxyTarget.NONE, CaptureChannel.WECHAT_NOTIFICATION, null, "hash", 100_000
    )
    private val bank = payment.copy(
        channel = CaptureChannel.BANK_SMS,
        bankCode = "CMB",
        hasMerchantName = false,
        normalizedName = "招行卡支出",
        name = "招行卡支出"
    )
    private val proxy = bank.copy(isThirdPartyProxy = true, proxyTarget = ProxyTarget.WECHAT)

    private fun ParsedCapture.candidate(id: String = "event") = DedupCandidate(
        id, timestampMillis, type, amountFen, channel, bankCode, normalizedName,
        hasMerchantName, isThirdPartyProxy, proxyTarget, senderKey = senderKey,
        tradeRefs = tradeRefs, isRefund = isRefund
    )

    private fun decide(current: ParsedCapture, previous: ParsedCapture) =
        CaptureDedupPolicy.decide(current, false, listOf(previous.candidate()))

    @Test
    fun exactFingerprintOnlySkipsTheSameChannel() {
        assertEquals(
            SkipDuplicate,
            CaptureDedupPolicy.decide(payment, true, listOf(payment.candidate()))
        )
        assertEquals(
            UpgradeMerchant(proxy.candidate()),
            CaptureDedupPolicy.decide(payment, true, listOf(proxy.candidate()))
        )
    }

    @Test
    fun tradeReferenceWinsOverMerchantAndConflictBlocksProxyAndUndo() {
        val ref = TradeRefDigest(TradeRefKind.TRADE_NO, "a".repeat(64))
        val order = ref.copy(kind = TradeRefKind.ORDER_NO)
        val current = payment.copy(tradeRefs = setOf(order, ref))
        val conflict = proxy.copy(tradeRefs = setOf(order, ref.copy(sha256 = "b".repeat(64))))
        assertEquals(InsertNew, decide(current, conflict))
        assertFalse(CaptureDedupPolicy.matchesUndone(current, conflict.candidate()))
        val named = payment.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION).candidate("named")
        val strong = bank.copy(tradeRefs = setOf(ref)).candidate("strong")
        assertEquals(
            UpgradeMerchant(strong),
            CaptureDedupPolicy.decide(current, false, listOf(named, strong))
        )
        assertTrue(CaptureDedupPolicy.matchesUndone(current, strong))
        val same = bank.copy(tradeRefs = setOf(ref))
        assertEquals(InsertNew, decide(current, same.copy(amountFen = 101)))
        assertEquals(InsertNew, decide(current, same.copy(timestampMillis = 1)))
    }

    @Test
    fun partialRefundsRequireDistinctRefundEvidenceNotAnOriginalOrder() {
        val order = TradeRefDigest(TradeRefKind.ORDER_NO, "a".repeat(64))
        val page = payment.copy(
            type = TransactionType.INCOME,
            channel = CaptureChannel.ALIPAY_ACCESSIBILITY_V2,
            hasMerchantName = false,
            isRefund = true,
            tradeRefs = setOf(order)
        )
        val notice = page.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION)
        // 原订单号不是本次退款的强证据，不能跨平台认领。
        assertEquals(
            InsertNew,
            decide(page, notice.copy(channel = CaptureChannel.WECHAT_NOTIFICATION))
        )
        val refund = order.copy(kind = TradeRefKind.REFUND_NO)
        val first = page.copy(tradeRefs = setOf(refund))
        val second = notice.copy(tradeRefs = setOf(refund.copy(sha256 = "b".repeat(64))))
        assertEquals(InsertNew, decide(first, second))
        val same = notice.copy(tradeRefs = setOf(refund))
        assertEquals(MergeSkip(same.candidate()), decide(first, same))
    }

    @Test
    fun bankFirstUpgradesOnlyWithMerchantAndMatchingTarget() {
        assertEquals(UpgradeMerchant(proxy.candidate()), decide(payment, proxy))
        val unnamed = payment.copy(hasMerchantName = false)
        assertEquals(MergeSkip(proxy.candidate()), decide(unnamed, proxy))
        val alipay = payment.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION)
        assertEquals(InsertNew, decide(alipay, proxy))
        val generic = proxy.copy(proxyTarget = ProxyTarget.GENERIC)
        assertEquals(UpgradeMerchant(generic.candidate()), decide(alipay, generic))
    }

    @Test
    fun paymentFirstSkipsMatchingBankProxyOnly() {
        assertEquals(MergeSkip(payment.candidate()), decide(proxy, payment))
        assertEquals(InsertNew, decide(proxy.copy(proxyTarget = ProxyTarget.ALIPAY), payment))
        assertEquals(InsertNew, decide(bank, payment))
        assertEquals(InsertNew, decide(payment, bank))
    }

    @Test
    fun merchantMustMatchAcrossDifferentChannels() {
        val named = bank.copy(hasMerchantName = true, name = "SHOP", normalizedName = "shop")
        assertEquals(MergeSkip(named.candidate()), decide(payment, named))
        assertEquals(InsertNew, decide(payment, named.copy(normalizedName = "other")))
        assertEquals(InsertNew, decide(payment, payment))
    }

    @Test
    fun unnamedBankPairNeedsSameNonemptyCodeAndDistinctChannels() {
        val app = bank.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION)
        assertEquals(MergeSkip(bank.candidate()), decide(app, bank))
        assertEquals(InsertNew, decide(app.copy(bankCode = "ABC"), bank))
        assertEquals(InsertNew, decide(app.copy(bankCode = null), bank.copy(bankCode = null)))
        assertEquals(InsertNew, decide(app, app))
        assertEquals(InsertNew, decide(app.copy(hasMerchantName = true), bank))
    }

    @Test
    fun smsPairUpgradesInEitherOrderOnlyWithMatchingIdentity() {
        val notification = bank.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION)
        val named = notification.copy(hasMerchantName = true, normalizedName = "shop")
        assertEquals(UpgradeMerchant(bank.candidate()), decide(named, bank))
        assertEquals(MergeSkip(named.candidate()), decide(bank, named))
        assertEquals(
            UpgradeMerchant(notification.candidate()),
            decide(bank.copy(hasMerchantName = true), notification)
        )
        assertEquals(InsertNew, decide(named, bank.copy(bankCode = "ABC")))
        assertEquals(InsertNew, decide(named, bank.copy(hasMerchantName = true)))
        val direct = named.copy(channel = CaptureChannel.BANK_SMS)
        assertEquals(MergeSkip(direct.candidate()), decide(named, direct))
        assertEquals(InsertNew, decide(named, direct.copy(bankCode = "ABC")))
        assertEquals(InsertNew, decide(named, direct.copy(normalizedName = "other")))
        val refs = setOf(TradeRefDigest(TradeRefKind.TRADE_NO, "a".repeat(64)))
        val different = direct.copy(normalizedName = "other", tradeRefs = refs)
        assertEquals(InsertNew, decide(named.copy(tradeRefs = refs), different))
    }

    @Test
    fun customSmsPairRequiresTwoUnknownBanksAndSameNonemptySender() {
        val direct = bank.copy(bankCode = null, senderKey = "12345")
        val notification = direct.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION)
        assertEquals(MergeSkip(direct.candidate()), decide(notification, direct))
        val named = direct.copy(hasMerchantName = true, normalizedName = "shop")
        val notice = named.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION)
        assertEquals(MergeSkip(named.candidate()), decide(notice, named))
        assertEquals(InsertNew, decide(notice, named.copy(senderKey = "12346")))
        assertEquals(InsertNew, decide(notification, direct.copy(senderKey = "12346")))
        assertEquals(InsertNew, decide(notification, direct.copy(bankCode = "CMB")))
        assertEquals(
            InsertNew,
            decide(notification.copy(senderKey = null), direct.copy(senderKey = null))
        )
    }

    @Test
    fun minuteIsInclusiveAndRequiresSameAmountAndDirection() {
        listOf(59_999L, 60_000L).forEach {
            val previous = proxy.copy(timestampMillis = payment.timestampMillis - it)
            assertEquals(UpgradeMerchant(previous.candidate()), decide(payment, previous))
        }
        val expired = proxy.copy(timestampMillis = payment.timestampMillis - 60_001L)
        assertEquals(InsertNew, decide(payment, expired))
        assertEquals(InsertNew, decide(payment, proxy.copy(amountFen = 101)))
        assertEquals(InsertNew, decide(payment, proxy.copy(type = TransactionType.INCOME)))
    }

    @Test
    fun syncWindowIsSymmetricAndRealtimeStaysAtOneMinute() {
        val bill = payment.copy(
            channel = CaptureChannel.WECHAT_BILL_SYNC,
            timestampMillis = 220_000
        )
        val page = payment.copy(channel = CaptureChannel.WECHAT_ACCESSIBILITY_PAGE)
        for ((first, second) in listOf(page to bill, bill to page)) {
            assertEquals(120_000L, CaptureDedupPolicy.windowMillis(first.channel, second.channel))
            assertEquals(MergeSkip(second.candidate()), decide(first, second))
        }
        assertEquals(InsertNew, decide(page, bill.copy(timestampMillis = 220_001)))
        assertEquals(InsertNew, decide(bill.copy(timestampMillis = 220_001), page))
        assertEquals(60_000L, CaptureDedupPolicy.windowMillis(payment.channel, page.channel))
        assertEquals(InsertNew, decide(payment, page.copy(timestampMillis = 160_001)))
    }

    @Test
    fun revokedNotificationConsumesOnlyOneDelayedProxyAndRequiresUniqueMerchant() {
        val old = payment.candidate()
        val delayed = proxy.copy(timestampMillis = payment.timestampMillis + 2_000)
        fun claim(entry: ParsedCapture, vararg revoked: DedupCandidate) =
            CaptureDedupPolicy.decide(entry, false, emptyList(), revoked.toList())
        assertEquals(ConsumeUndone(old), claim(delayed, old))
        val claimed = old.copy(mergedChannels = old.mergedChannels + delayed.channel)
        assertEquals(InsertNew, claim(delayed, claimed))
        assertEquals(InsertNew, claim(payment.copy(stableEventKey = "next"), old))
        val page = payment.copy(channel = CaptureChannel.WECHAT_ACCESSIBILITY_PAGE)
        assertEquals(InsertNew, claim(page, old, payment.candidate("another")))
    }

    @Test
    fun committedWinsBeforeUniqueRevokedClaimAndNextBillSequenceStaysIndependent() {
        val next = payment.copy(channel = CaptureChannel.WECHAT_BILL_SYNC, stableEventKey = "seq1")
        val old = payment.candidate("old")
        val current = payment.candidate("new")
        fun choose(undone: DedupCandidate) =
            CaptureDedupPolicy.decide(next, false, listOf(current), listOf(undone))
        assertEquals(MergeSkip(current), choose(old))
        assertTrue(CaptureDedupPolicy.matchesUndone(next, old))
        val seq0 = next.candidate("first").copy(eventKeys = setOf("seq0"))
        assertFalse(CaptureDedupPolicy.matchesUndone(next, seq0))
        val seq1 = seq0.copy(eventKeys = setOf("seq1"), capturedAt = next.timestampMillis - 30_000)
        assertEquals(ConsumeUndone(seq1), choose(seq1))
        val ref = setOf(TradeRefDigest(TradeRefKind.TRADE_NO, "1".repeat(64)))
        val revoked = old.copy(tradeRefs = ref, capturedAt = next.timestampMillis - 30_000)
        val decision = CaptureDedupPolicy.decide(
            next.copy(tradeRefs = ref),
            false,
            listOf(current),
            listOf(revoked)
        )
        assertEquals(ConsumeUndone(revoked), decision)
    }

    @Test
    fun providerRefundClaimIsUniqueAndCannotBeRepeated() {
        val pairs = listOf(
            CaptureChannel.ALIPAY_NOTIFICATION to CaptureChannel.ALIPAY_BILL_SYNC,
            CaptureChannel.WECHAT_ACCESSIBILITY_PAGE to CaptureChannel.WECHAT_BILL_SYNC
        )
        for ((source, sync) in pairs) {
            val first = payment.copy(
                channel = source,
                type = TransactionType.INCOME,
                isRefund = true
            )
            val bill = first.copy(
                channel = sync,
                normalizedName = "退款-shop",
                timestampMillis = 220_000
            )
            assertEquals(MergeSkip(first.candidate()), decide(bill, first))
            assertEquals(MergeSkip(bill.candidate()), decide(first, bill))
            val anonymous = first.copy(hasMerchantName = false)
            assertEquals(UpgradeMerchant(anonymous.candidate()), decide(bill, anonymous))
            val claimed = first.candidate().copy(mergedChannels = setOf(source, sync))
            assertEquals(InsertNew, CaptureDedupPolicy.decide(bill, false, listOf(claimed)))
            val partials = listOf(first.candidate("a"), first.candidate("b"))
            assertEquals(InsertNew, CaptureDedupPolicy.decide(bill, false, partials))
            assertEquals(InsertNew, decide(bill.copy(normalizedName = "other"), first))
            assertEquals(InsertNew, decide(bill.copy(isRefund = false), first))
            assertEquals(InsertNew, decide(bill.copy(timestampMillis = 220_001), first))
        }
    }

    @Test
    fun bankRefundStillRequiresMatchingSmsBodyKey() {
        val direct = bank.copy(type = TransactionType.INCOME, isRefund = true, refundSmsKey = "key")
        val previous = direct.copy(channel = CaptureChannel.BANK_SMS_NOTIFICATION).candidate()
        val same = previous.copy(eventKeys = setOf("key"))
        assertEquals(InsertNew, CaptureDedupPolicy.decide(direct, false, listOf(previous)))
        assertEquals(MergeSkip(same), CaptureDedupPolicy.decide(direct, false, listOf(same)))
    }

    @Test
    fun ambiguousProxyCandidatesNeverSelectByRecency() {
        val named = payment.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION).candidate("named")
        val recent = proxy.copy(timestampMillis = 99_999).candidate("recent")
        val old = proxy.copy(timestampMillis = 99_998).candidate("old")
        val decision = CaptureDedupPolicy.decide(payment, false, listOf(named, recent, old))
        assertEquals(InsertNew, decision)
    }

    @Test
    fun threeChannelsMergeIntoOneMainEventWhileSameChannelStaysSeparate() {
        val afterSms = payment.candidate("main").copy(
            mergedChannels = setOf(CaptureChannel.WECHAT_NOTIFICATION, CaptureChannel.BANK_SMS)
        )
        val bankAppProxy = proxy.copy(channel = CaptureChannel.BANK_APP_NOTIFICATION)
        assertEquals(
            MergeSkip(afterSms),
            CaptureDedupPolicy.decide(bankAppProxy, false, listOf(afterSms))
        )
        assertEquals(
            InsertNew,
            CaptureDedupPolicy.decide(proxy, false, listOf(afterSms))
        )
        assertEquals(
            InsertNew,
            CaptureDedupPolicy.decide(payment, false, listOf(afterSms))
        )
    }
}
