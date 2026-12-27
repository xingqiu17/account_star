package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupCandidate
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
        assertEquals(InsertNew, decide(page, notice))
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
