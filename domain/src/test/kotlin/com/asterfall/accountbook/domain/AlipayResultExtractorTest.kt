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
    fun onlineCheckoutAcceptsReturnToAppAndPaidAmount() {
        val lines = listOf("支付成功", "实付款：¥18.50", "收款方", "合成店", "返回应用")
        val paid = requireNotNull(AlipayResultExtractor.extract(lines, today))
        assertEquals(1850L, paid.amountFen)
        assertEquals("合成店", paid.merchantName)
        assertNull(AlipayResultExtractor.extract(lines + "订单详情", today))
        assertNull(AlipayResultExtractor.extract(lines + "待确认", today))
    }

    @Test
    fun transferContainerAndChildShowTheSamePrincipal() {
        val lines = listOf(
            "转账成功￥1.00", "转账成功", "1.00", "收款方", "测试收款方", "付款方式", "账户余额", "完成", "回首页"
        )
        val result = requireNotNull(AlipayResultExtractor.extract(lines, today))
        assertEquals(EXPENSE, result.type)
        assertEquals(100L, result.amountFen)
        assertEquals("测试收款方", result.merchantName)
        assertEquals(result, AlipayResultExtractor.extract(lines - "完成", today))
        assertEquals(100000L, page("支付成功", "￥1000", "1,000.00")?.amountFen)
        for (extra in listOf("80.00", "80 元", "1,080.00", "配送费\n1.00", "配送费\n80.00")) {
            assertNull(extra, page("转账成功￥1.00", extra))
        }
        for (other in listOf("收款码", "付款码", "确认支付", "首页", "支付宝首页", "同名卡间转账")) {
            assertNull(other, page("转账成功￥1.00", other))
        }
    }

    @Test
    fun transferEditorIsNotAResultButResultAmountLabelsAreValid() {
        for (label in listOf("转账金额", "付款金额", "转账给")) {
            assertFalse(label, AlipayResultExtractor.isNonResultPage(listOf(label, "测试收款方")))
        }
        for (label in listOf("确认转账", "确认支付", "立即付款", "收款码", "付款码", "扫一扫", "账单详情", "全部账单")) {
            assertTrue(label, AlipayResultExtractor.isNonResultPage(listOf(label)))
            val mixed = listOf("转账成功￥1.00", label)
            assertFalse(label, AlipayResultExtractor.isNonResultPage(mixed))
            assertNull(label, page(*mixed.toTypedArray()))
        }
        assertFalse(AlipayResultExtractor.isNonResultPage(listOf("转账成功", "转账金额", "1元")))
        assertEquals(100L, page("转账成功", "转账金额", "1元")?.amountFen)
    }

    @Test
    fun minutePrecisionIsMetadataNotAnIntegerAmount() {
        for (time in listOf(
            "2026-12-20 12:30",
            "2026-12-20 12:30:00",
            "2026年12月20日 12:30",
            "12:30",
            "12:30:00"
        )) {
            val result = page("转账成功￥1.00", "转账时间", time)
            assertEquals(time, 100L, result?.amountFen)
            assertEquals(time, 100L, page("转账成功￥1.00", "转账时间：$time")?.amountFen)
            assertNull(page("转账成功￥1.00", "转账时间", time, "实际扣款：80"))
        }
    }

    @Test
    fun creationAndOriginalOrderDatesDoNotOverrideSettlement() {
        val paid = page("支付成功￥1.00", "创建时间：2026-12-19", "支付时间：2026-12-20")
        assertEquals(today, paid?.transactionDate)
        for (label in listOf("原订单创建时间", "原交易时间", "原订单支付时间", "原交易付款日期")) {
            val refund = page("退款到账￥1.00", "$label：2026-12-12", "到账日期：2026-12-20")
            assertEquals(label, today, refund?.transactionDate)
        }
        assertNull(page("支付成功￥1.00", "创建时间：2026-12-19", "支付时间：2024-01-10"))
    }

    @Test
    fun paymentMethodAndDepositDestinationAreNotSelfTransfers() {
        val paid = page("转账成功￥1.00", "收款方", "测试甲", "付款方式", "我的银行卡")
        assertEquals(EXPENSE, paid?.type)
        assertEquals("测试甲", paid?.merchantName)
        val received = page("收到转账￥1.00", "付款方", "测试甲", "已存入我的银行卡")
        assertEquals(INCOME, received?.type)
        assertEquals("测试甲", received?.merchantName)
        assertEquals(EXPENSE, page("转账成功￥1.00", "支付方式：本人银行卡")?.type)
        val creditedToCard = page("收到转账￥1.00", "付款方", "测试甲", "收款账户：我的银行卡")
        assertEquals(INCOME, creditedToCard?.type)
        assertEquals("测试甲", creditedToCard?.merchantName)
        assertNull(page("转账成功￥1.00", "转账 至 本人银行卡"))
        assertNull(page("转账成功￥1.00", "转账给：本人银行卡"))
        assertNull(page("转账成功￥1.00", "收款方", "我的银行卡"))
        assertNull(page("转账成功￥1.00", "收款方：", "我的银行卡"))
    }

    @Test
    fun yuebaoAsPaymentMethodIsAllowedButInternalFundTransfersStayBlocked() {
        val transfer = requireNotNull(
            AlipayResultExtractor.extract(
                listOf(
                    "转账成功￥1.00",
                    "转账成功",
                    "1.00",
                    "收款方",
                    "测试收款方",
                    "付款方式",
                    "余额宝",
                    "完成",
                    "回首页"
                ),
                today
            )
        )
        assertEquals(EXPENSE, transfer.type)
        assertEquals(100L, transfer.amountFen)
        assertEquals("测试收款方", transfer.merchantName)
        val out = requireNotNull(page("转出成功￥1.00", "收款方", "测试甲", "付款方式", "余额宝"))
        assertEquals(EXPENSE, out.type)
        assertEquals("测试甲", out.merchantName)
        val pay = requireNotNull(page("支付成功￥12.50", "收款方", "测试店", "付款方式", "余额宝"))
        assertEquals(1250L, pay.amountFen)
        val received = requireNotNull(page("收到转账￥1.00", "付款方", "测试甲", "已存入余额宝"))
        assertEquals(INCOME, received.type)
        assertEquals("测试甲", received.merchantName)
        assertNull(page("支付成功", "支付方式", "余额宝", "88.00元"))
        assertNull(page("转账成功￥1.00", "收款方", "余额宝"))
        assertNull(page("转账成功￥1.00", "转账给：余额宝"))
        assertNull(page("转账成功￥1.00", "余额宝转入"))
        assertNull(page("转账成功￥1.00", "转出到余额宝"))
        assertNull(page("收款成功￥1.00", "余额宝收益"))
    }

    @Test
    fun currentDatesMustBeTodayButOriginalDatesAreNotTheRefundDate() {
        for (label in listOf("原交易时间", "原订单日期", "原支付日期", "原付款时间")) {
            val refund = page("退款到账", "￥1.00", "$label：2026-12-12", "到账日期：2026-12-20")
            assertEquals(label, today, refund?.transactionDate)
        }
        val labels = listOf("支付时间", "付款时间", "交易时间", "转账时间", "收款时间", "完成时间", "到账时间", "到账日期")
        for (label in labels) {
            assertNull(label, page("支付成功￥1.00", "$label：2024-01-10"))
            assertEquals(label, 100L, page("支付成功￥1.00", label, "2026-12-20 12:30:00")?.amountFen)
        }
        assertNull(page("退款到账￥1.00", "到账日期：2026-12-19"))
    }

    @Test
    fun receiptActionsAreNotSettledStatuses() {
        for (action in listOf("确认收款", "待你收款", "待您确认", "等待对方领取", "请领取", "等待您收款")) {
            assertNull(action, page("收到转账￥1.00", action))
        }
        for (status in listOf("对方已确认收款", "收款成功", "已收款", "已存入余额")) {
            assertEquals(status, INCOME, page("收到转账￥1.00", status)?.type)
        }
    }

    @Test
    fun integerFieldsCannotOverridePrincipalButMetadataIsAllowed() {
        val conflicts = listOf(
            "实际扣款：80",
            "费用80",
            "其他项目:80",
            "其他项目：1",
            "实际扣款：80.00",
            "实际扣款金额\n-80.00"
        )
        for (line in conflicts) {
            assertNull(line, page("转账成功￥1.00", line))
        }
        for (line in listOf(
            "支付时间：12:30:00",
            "卡尾号：0000",
            "订单号：00000000000000000001",
            "交易单号：00000000000000000002"
        )) {
            assertEquals(line, 100L, page("支付成功￥1.00", line)?.amountFen)
        }
        assertEquals(100L, page("支付成功￥1.00", "1")?.amountFen)
    }

    @Test
    fun structuredFieldsAreNeverCounterparties() {
        val fields = listOf(
            "转账说明", "付款说明", "商品说明", "备注", "留言", "到账时间", "创建时间", "交易单号", "订单号",
            "商户单号", "流水号", "知道了", "备注：测试内容", "其他字段:测试内容"
        )
        for (field in fields) {
            assertNull(field, requireNotNull(page("转账成功￥1.00", "收款方", field)).merchantName)
        }
        assertEquals("测试收款方", page("转账成功￥1.00", "收款方", "测试收款方")?.merchantName)
    }

    @Test
    fun missingCounterpartyNeverConsumesAnAdjacentField() {
        for (field in listOf("付款方式", "支付方式", "交易时间", "转账时间", "完成", "回首页")) {
            val raw = page("转账成功￥1.00", "转账成功", "1.00", "收款方", field)
            assertNull(field, requireNotNull(raw).merchantName)
        }
    }

    @Test
    fun unconsumedSignedOrLabeledAmountsRejectTheFrame() {
        for (extra in listOf(
            "实际扣款金额：80.00",
            "实际扣款金额\n-80.00",
            "实际扣款金额：1.00",
            "配送费\n+80.00",
            "其他项目：80.00",
            "其他项目\n−80.00",
            "其他项目：-80",
            "未知金额：80",
            "其他项目，1.00"
        )) {
            assertNull(extra, page("转账成功￥1.00", "转账成功", "1.00", extra))
        }
    }

    @Test
    fun balanceAfterPaymentMethodIsNotPrincipal() {
        for (label in listOf("账户余额", "零钱余额", "可用余额", "余额")) {
            assertNull(label, page("支付成功", "支付方式", label, "88.00元"))
            assertEquals(100L, page("支付成功￥1.00", "付款方式", label, "88.00元")?.amountFen)
        }
    }

    @Test
    fun rejectHistoryPendingReceiptOwnCardsAndBillList() {
        assertNull(page("转账详情", "转账成功", "￥1.00", "转账时间：2024-01-10"))
        assertNull(page("转账成功￥1.00", "交易时间", "2024年1月10日"))
        assertNull(page("转账成功￥1.00", "转账日期：2024/01/10"))
        assertEquals(100L, page("转账成功￥1.00", "转账时间：2026-12-20 12:00")?.amountFen)
        assertNull(page("支付成功￥1.00", "账单", "本月"))
        for (status in listOf("请确认收款", "等待确认", "待对方收款")) {
            assertNull(status, page("收到转账￥1.00", status))
        }
        for (card in listOf("转到我的银行卡", "转入我的银行卡", "转入本人银行卡", "转账到我的银行卡")) {
            assertNull(card, page("转账成功￥1.00", card))
        }
    }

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
            page("退款成功", "申请退款金额20元", "退款到账金额15元", "原支付时间2026-11-12", "到账日期2026-12-20")
        )
        assertEquals(INCOME, result.type)
        assertEquals(1500L, result.amountFen)
        assertEquals(today, result.transactionDate)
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
