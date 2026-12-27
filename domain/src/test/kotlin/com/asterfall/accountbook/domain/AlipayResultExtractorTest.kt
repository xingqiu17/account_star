package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.StructuredCapture
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.rule.AlipayResultExtractor
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlipayResultExtractorTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-20T01:00:00Z"), ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 20)
    private val parser = CaptureMessageParser(LedgerCalendar(clock))
    private fun page(vararg lines: String) =
        AlipayResultExtractor.extract(lines.toList() + "完成", today)
    private fun signal(result: StructuredCapture) = RawCaptureSignal(
        CaptureChannel.ALIPAY_ACCESSIBILITY_V2,
        AlipayResultExtractor.PACKAGE,
        "",
        "失败 899元",
        clock.millis(),
        structured = result
    )

    @Test
    fun scanCodeMerchantOnlineAndTransfersUseRealCounterparty() {
        for (title in listOf("扫码支付成功", "付款码付款成功", "消费成功", "网购支付成功", "转账成功", "已转账")) {
            val paid = requireNotNull(page(title, "￥7.50", "收款方", "合成店"))
            assertEquals(EXPENSE, paid.type)
            assertEquals("合成店", paid.merchantName)
            assertEquals(750L, paid.amountFen)
        }
        for (title in listOf("收款成功", "收款到账", "转账已到账", "收到转账")) {
            val received = requireNotNull(page(title, "到账金额：+7.50元", "付款方：合成甲"))
            assertEquals(INCOME, received.type)
            assertEquals("合成甲", received.merchantName)
        }
    }

    @Test
    fun inlineHeadlinesAndMalformedOrConflictingNumbers() {
        assertEquals(750L, page("支付成功 ￥7.50")?.amountFen)
        assertEquals(INCOME, page("收款码收款成功", "7.50元")?.type)
        assertNull(page("支付成功", "1.234元"))
        assertNull(page("支付成功", "1,00元"))
        assertNull(page("支付成功", "实付75元", "80.00"))
        assertNull(page("支付成功", "实付75元", "订单号TEST01", "订单号TEST02"))
        assertNull(page("退款成功", "实际到账金额15元", "到账日期2026-12-21"))
        assertNull(page("退款成功", "实际到账金额15元", "尚未到账"))
    }

    @Test
    fun defaultNamesNeverActivateExactMappings() {
        for ((title, expected) in mapOf(
            "支付成功" to "支付宝支出",
            "转账成功" to "支付宝转账",
            "收款成功" to "支付宝收款",
            "转账到账" to "支付宝收款",
            "退款到账" to "支付宝退款"
        )) {
            val raw = signal(requireNotNull(page(title, "7.50元")))
            val entry = requireNotNull(parser.parse(raw))
            assertFalse(entry.hasMerchantName)
            val mapping = CaptureMapping(1, entry.type, expected, expected, "不应命中", 2)
            assertEquals(expected, CaptureMappingRules.resolve(entry, mapping, null, 1).name)
        }
    }

    @Test
    fun rejectsHistoryNonPaymentsUnsettledAndContradictoryResults() {
        val blocked = listOf(
            "账单详情", "全部账单", "账单列表", "交易记录", "收支明细", "我的账单", "账单分类", "对此订单有疑问",
            "查看往来记录", "失败", "取消", "关闭", "处理中", "待支付", "待付款", "待到账", "待确认", "余额宝转入",
            "转出到余额宝", "本人账户互转", "花呗还款", "信用卡还款", "借呗还款", "理财", "基金", "黄金", "定期",
            "USD", "港币", "€", "收款成功"
        )
        for (line in blocked) assertNull(line, page("支付成功", "￥7.50", line))
        assertNull(AlipayResultExtractor.extract(listOf("支付成功", "7.50元"), today))
        assertNull(page("支付记录", "7.50元"))
        assertNull(page("支付成功", "7.50"))
        assertNull(page("支付成功", "+7.50元"))
    }

    @Test
    fun nonPrincipalFieldsNeverBecomeTheTransaction() {
        assertNull(page("支付成功", "账户余额：88.00元"))
        assertNull(page("转账成功", "手续费：1元"))
        for (label in listOf(
            "余额", "账户余额", "可用余额", "额度", "可用额度", "剩余额度", "手续费", "服务费", "运费", "税费",
            "积分", "奖励金", "收益"
        )) {
            assertNull(label, page("支付成功", "$label：88.00元"))
            assertNull(label, page("支付成功", label, "￥88.00"))
            assertEquals(label, 750L, page("支付成功", "7.50元", "$label：1元")?.amountFen)
        }
        assertEquals(750L, page("转账成功", "实际付款7.50元，手续费1元")?.amountFen)
        assertEquals(750L, page("转账成功", "转账金额：7.50元", "手续费", "1元")?.amountFen)
        assertEquals(750L, page("支付成功", "支付金额：7.50元", "运费：1元")?.amountFen)
        assertNull(page("支付成功", "账户余额：88.00元", "手续费：1元"))
        assertEquals(750L, page("支付成功", "商户：测试店", "7.50元，手续费1元")?.amountFen)
        assertNull(page("支付成功", "未知项目：7.50元", "手续费1元"))
        assertNull(page("支付成功", "未知项目：", "7.50元"))
    }

    @Test
    fun unknownSplitLabelsAndSpacedAmountsRejectTheEntireFrame() {
        assertNull(page("支付成功", "账户可用金额", "888.00元"))
        assertNull(page("支付成功", "配送费", "￥6.00"))
        assertNull(page("支付成功", "实际付款7.50元", "其他项目：80 元"))
        assertNull(page("支付成功", "实际付款7.50元", "配送费", "￥6.00"))
        assertEquals(750L, page("支付成功", "¥7.50", "收款方", "测试店")?.amountFen)
        assertEquals(750L, page("支付成功", "原价8元", "优惠0.50元", "实付", "7.50 元")?.amountFen)
    }

    @Test
    fun standalonePaymentAfterDiscountBreakdownMustBalance() {
        val paid = requireNotNull(page("支付成功", "原价100元", "优惠20元", "红包抵扣5元", "￥75.00"))
        assertEquals(EXPENSE, paid.type)
        assertEquals(7500L, paid.amountFen)
        assertEquals(7500L, page("支付成功", "原价100元，优惠20元，红包抵扣5元", "￥75.00")?.amountFen)
        assertNull(page("支付成功", "原价100元", "优惠20元", "红包抵扣5元", "￥80.00"))
        assertNull(page("支付成功", "原价100元", "优惠25元", "配送费", "￥75.00"))
    }

    @Test
    fun standalonePaymentAfterSplitMerchantOrPaymentMethod() {
        val paid = requireNotNull(page("支付成功", "收款方", "测试店", "￥75.00"))
        assertEquals(EXPENSE, paid.type)
        assertEquals(7500L, paid.amountFen)
        assertEquals("测试店", paid.merchantName)
        assertEquals(7500L, page("支付成功", "付款方式", "付款码", "￥75.00")?.amountFen)
        assertEquals(7500L, page("支付成功", "支付方式：银行卡", "￥75.00")?.amountFen)
        assertNull(page("支付成功", "付款方式", "账户可用金额", "888.00元"))
        assertNull(page("支付成功", "收款方", "测试店", "手续费", "￥6.00"))
    }

    @Test
    fun actualPaymentOrCorroboratedDiscountsOnly() {
        val details = "原价100元，优惠20元，红包抵扣5元"
        for (label in listOf("实付", "实际付款", "实付金额", "实际支付")) {
            assertEquals(7500L, page("支付成功", details, label, "￥75.00")?.amountFen)
        }
        assertEquals(7500L, page("支付成功", "75元", details)?.amountFen)
        assertNull(page("支付成功", details))
        assertNull(page("支付成功", "80元", details))
        assertNull(page("付款成功", "实付75元", "实付金额80元"))
        assertNull(page("付款成功", "实付75元", "80元"))
        assertNull(page("付款成功", "100元", "优惠20元"))
        assertNull(page("付款成功", "75元", "100元"))
    }

    @Test
    fun refundRequiresCreditingAndUsesCreditDateNotPurchaseDate() {
        assertNull(page("退款成功", "退款金额20元"))
        assertNull(page("退款成功", "申请退款金额20元", "15元"))
        val result = requireNotNull(
            page("退款成功", "申请退款金额20元", "退款到账金额15元", "原支付时间2026-11-12", "到账日期2026-12-19")
        )
        assertEquals(INCOME, result.type)
        assertEquals(1500L, result.amountFen)
        assertEquals(today.minusDays(1), result.transactionDate)
    }

    @Test
    fun structuredValidationDoesNotReparseBodyAndNoPlaintextEscapes() {
        val result = requireNotNull(page("支付成功", "7.50元", "订单号：test-0123", "商户：合成店"))
        val raw = signal(result)
        assertEquals("合成店", parser.parse(raw)?.name)
        assertNull(parser.parse(signal(result.copy(amountFen = 0))))
        assertNull(parser.parse(signal(result.copy(transactionDate = today.plusDays(1)))))
        assertNull(parser.parse(signal(result.copy(merchantName = "\n"))))
        assertFalse(raw.toString().contains("合成店"))
        assertFalse(result.toString().contains("test-0123"))
        assertTrue(result.tradeRefs.single().sha256.matches(Regex("[a-f0-9]{64}")))
        val message = raw.copy(
            channel = CaptureChannel.ALIPAY_NOTIFICATION,
            body = "支付成功7.50元，订单号 TEST-0123",
            structured = null
        )
        assertEquals(result.tradeRefs, parser.parse(message)?.tradeRefs)
        assertEquals(
            result.tradeRefs,
            parser.parse(message.copy(channel = CaptureChannel.BANK_SMS))?.tradeRefs
        )
        val payment = page("支付成功", "1元", "交易号", "abcd01", "订单号ABCD02")
        assertEquals(
            setOf(TradeRefKind.TRADE_NO, TradeRefKind.ORDER_NO),
            payment?.tradeRefs?.map { it.kind }?.toSet()
        )
    }

    @Test
    fun compoundRefundLabelsAllIdentifyTheCurrentRefund() {
        for (label in listOf("退款交易号", "退款订单号", "退款流水号", "退款单号", "退单号", "退款编号")) {
            val refund = page("退款到账", "7.50元", "${label}ABC123")
            assertEquals(label, TradeRefKind.REFUND_NO, refund?.tradeRefs?.singleOrNull()?.kind)
        }
    }

    @Test
    fun originalReferencesAreNotCurrentRefundNumbers() {
        for (label in listOf("原交易号", "原订单号", "原支付单号", "原商户单号")) {
            val original = requireNotNull(page("退款到账", "1元", "${label}abcd01"))
            assertTrue(original.isRefund)
            assertTrue(original.tradeRefs.isEmpty())
            val refund = page("退款到账", "1元", "${label}abcd01", "退款单号ABCD02")
            assertEquals(TradeRefKind.REFUND_NO, refund?.tradeRefs?.single()?.kind)
            val message = signal(original).copy(
                channel = CaptureChannel.ALIPAY_NOTIFICATION,
                structured = null,
                body = "退款到账1元，${label}abcd01，退款单号ABCD02"
            )
            val parsed = requireNotNull(parser.parse(message))
            assertTrue(parsed.isRefund)
            assertEquals(refund?.tradeRefs, parsed.tradeRefs)
        }
    }
}
