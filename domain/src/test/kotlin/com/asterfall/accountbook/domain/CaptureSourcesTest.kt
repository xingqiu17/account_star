package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.rule.CaptureInternalTransferRules
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSourcesTest {
    private val clock = Clock.fixed(Instant.parse("2026-08-10T00:00:00Z"), ZoneOffset.UTC)
    private val calendar = LedgerCalendar(clock)
    private val parser = CaptureMessageParser(calendar)
    private val source = RawCaptureSignal(
        CaptureChannel.WECHAT_NOTIFICATION,
        "test",
        "微信支付",
        "支付成功20元",
        clock.millis()
    )

    @Test
    fun onlyTheNewPageSourceIsActivatedByBothParents() {
        val config = AutoCaptureConfig(masterEnabled = true)
        val cursor = CaptureCatchUpCursor("epoch")
        assertFalse(config.billSyncEnabled)
        assertTrue(cursor.configured(config, 1).since.isEmpty())
        val enabled = config.copy(accessibilityEnabled = true, wechatAccessibilityEnabled = true)
        assertTrue(enabled.billSyncEnabled)
        assertFalse(enabled.copy(masterEnabled = false).wechatPageEnabled)
        assertFalse(enabled.copy(accessibilityEnabled = false).wechatPageEnabled)
        assertFalse(enabled.copy(wechatAccessibilityEnabled = false).wechatPageEnabled)
        val active = cursor.configured(enabled, 7)
        assertEquals(mapOf(CaptureChannel.WECHAT_ACCESSIBILITY_PAGE to 7L), active.since)
    }

    @Test
    fun allPageAndBillSourcesRequireValidatedStructuredData() {
        val result = StructuredCapture(EXPENSE, 300, calendar.today(), "合成店", "微信支付")
        for (channel in listOf(
            CaptureChannel.WECHAT_ACCESSIBILITY_PAGE,
            CaptureChannel.WECHAT_BILL_SYNC,
            CaptureChannel.ALIPAY_BILL_SYNC
        )) {
            val raw = source.copy(channel = channel, structured = result)
            assertEquals(300L, parser.parse(raw)?.amountFen)
            assertNull(parser.parse(raw.copy(structured = null)))
            assertNull(parser.parse(raw.copy(structured = result.copy(merchantName = "零钱通转入"))))
            assertNull(parser.parse(raw.copy(structured = result.copy(amountFen = 0))))
        }
        val legacy = source.copy(channel = CaptureChannel.ALIPAY_ACCESSIBILITY_V2)
        assertNull(parser.parse(legacy))
        assertNull(parser.parse(legacy.copy(structured = result)))
    }

    @Test
    fun walletTransfersRepaymentsAndUnsettledMovementsAreIgnored() {
        val blocked = listOf(
            "转入零钱通", "餘額寶轉出", "朝朝宝快速转入", "微信零钱充值", "支付宝余额提现", "提现到余额",
            "信用卡自动还款", "还款至花呗", "白条分期还款", "借呗提前还款", "微粒贷还款", "网商贷还款",
            "本人账户互转", "转账到本人银行卡", "失败", "取消", "交易关闭", "冻结", "免押", "待支付", "处理中", "无实际扣款"
        )
        for (label in blocked) {
            assertTrue(label, CaptureInternalTransferRules.shouldIgnore(label))
            assertNull(label, parser.parse(source.copy(body = "$label，支付成功2元")))
        }
    }

    @Test
    fun withdrawalArrivalIsNotPaymentIncome() {
        val wechat = source.copy(body = "提现成功，到账金额10.00元，资金来源：微信零钱")
        assertNull(parser.parse(wechat))
        val alipay = source.copy(
            channel = CaptureChannel.ALIPAY_NOTIFICATION,
            title = "支付宝",
            body = "余额资金提现已到账，到账金额10.00元"
        )
        assertNull(parser.parse(alipay))
        for (label in listOf("提现到账", "提现申请", "提现处理中", "提现至绑定银行卡", "微信零钱快速提现")) {
            assertTrue(label, CaptureInternalTransferRules.shouldIgnore(label))
        }
    }

    @Test
    fun withdrawalFundsArrivalIsIgnoredOnBothPaymentChannels() {
        val wechat = source.copy(body = "提现资金已到账10.00元")
        val alipay = wechat.copy(channel = CaptureChannel.ALIPAY_NOTIFICATION, title = "支付宝")
        assertNull(parser.parse(wechat))
        assertNull(parser.parse(alipay))
    }

    @Test
    fun normalFundingAndServiceTopUpsAreNotInternalTransfers() {
        val services = listOf("话费充值", "水费充值", "电费充值", "交通卡充值", "会员充值")
        for (service in services) {
            assertEquals(service, EXPENSE, parser.parse(source.copy(body = "${service}成功5元"))?.type)
        }
        for (label in listOf("花呗消费", "银行卡付款", "零钱支付", "余额支付", "转账给合成甲", "收到红包", "退款到账")) {
            assertFalse(label, CaptureInternalTransferRules.shouldIgnore(label))
        }
    }
}
