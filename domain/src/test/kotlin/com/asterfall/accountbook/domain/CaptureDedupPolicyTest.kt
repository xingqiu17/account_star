package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.DedupDecision.InsertNew
import com.asterfall.accountbook.domain.model.DedupDecision.MergeSkip
import com.asterfall.accountbook.domain.model.DedupDecision.SkipDuplicate
import com.asterfall.accountbook.domain.model.DedupDecision.UpgradeMerchant
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureDedupPolicyTest {
    @Test
    fun accessibilityPairsOnlyWithItsProviderAndMatchingBank() {
        val page = payment.copy(channel = CaptureChannel.WECHAT_ACCESSIBILITY)
        val unnamed = page.copy(hasMerchantName = false)
        assertEquals(UpgradeMerchant(unnamed.candidate()), decide(payment, unnamed))
        assertEquals(MergeSkip(payment.candidate()), decide(unnamed, payment))
        assertEquals(UpgradeMerchant(proxy.candidate()), decide(page, proxy))
        assertEquals(MergeSkip(page.candidate()), decide(proxy, page))
        val ali = page.copy(channel = CaptureChannel.ALIPAY_ACCESSIBILITY)
        assertEquals(InsertNew, decide(ali, payment))
        assertEquals(InsertNew, decide(ali, proxy))
        val app = proxy.copy(
            channel = CaptureChannel.BANK_APP_NOTIFICATION,
            proxyTarget = ProxyTarget.ALIPAY
        )
        assertEquals(UpgradeMerchant(app.candidate()), decide(ali, app))
        assertEquals(InsertNew, decide(ali.copy(timestampMillis = 160_001), app))
    }

    @Test
    fun sameAccessibilityPresentationUpgradesOrMergesWithoutMergingDistinctPayments() {
        val unnamed = payment.copy(
            channel = CaptureChannel.ALIPAY_ACCESSIBILITY,
            hasMerchantName = false,
            name = "支付宝支出",
            normalizedName = "支付宝支出",
            stableEventKey = "a11y:ali:1:1"
        )
        val named = unnamed.copy(hasMerchantName = true, name = "测试店", normalizedName = "测试店")
        val first = unnamed.candidate("e1").copy(eventKeys = setOf("a11y:ali:1:1"))
        assertEquals(UpgradeMerchant(first), CaptureDedupPolicy.decide(named, false, listOf(first)))

        val afterNotif = first.copy(
            hasMerchantName = true,
            normalizedName = "测试店",
            mergedChannels = setOf(
                CaptureChannel.ALIPAY_ACCESSIBILITY,
                CaptureChannel.ALIPAY_NOTIFICATION
            ),
            eventKeys = setOf("a11y:ali:1:1", "notif-1")
        )
        assertEquals(
            MergeSkip(afterNotif),
            CaptureDedupPolicy.decide(named, false, listOf(afterNotif))
        )

        val nextPayment = named.copy(stableEventKey = "a11y:ali:1:2")
        assertEquals(InsertNew, CaptureDedupPolicy.decide(nextPayment, false, listOf(afterNotif)))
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
        hasMerchantName, isThirdPartyProxy, proxyTarget
    )

    private fun decide(current: ParsedCapture, previous: ParsedCapture) =
        CaptureDedupPolicy.decide(current, false, listOf(previous.candidate()))

    @Test
    fun exactFingerprintWinsEvenWhenUpgradePossible() {
        assertEquals(
            SkipDuplicate,
            CaptureDedupPolicy.decide(payment, true, listOf(proxy.candidate()))
        )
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
    fun rulePriorityThenRecencySelectsExactlyOneCandidate() {
        val named = payment.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION).candidate("named")
        val recent = proxy.copy(timestampMillis = 99_999).candidate("recent")
        val old = proxy.copy(timestampMillis = 99_998).candidate("old")
        val decision = CaptureDedupPolicy.decide(payment, false, listOf(named, recent, old))
        assertEquals(UpgradeMerchant(recent), decision)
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
