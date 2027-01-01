package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.rule.AlipayBillPageParser
import com.asterfall.accountbook.domain.rule.WeChatBillParser
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BillParserTest {
    private val now = Instant.parse("2026-01-02T07:00:00Z").toEpochMilli()

    @Test
    fun packedTextRowsAreReadEvenWhenOnlyControlsHaveDescriptions() {
        val rows = listOf("账单", "转账-转给合成乙,今天 10:00,支出3.00元,按钮。")
        val bill = WeChatBillParser.parse(rows, now, listOf("返回"))
        assertEquals(300L, bill.rows.single().capture?.amountFen)
        assertTrue(AlipayBillPageParser.looksLikeBillPage(listOf("搜尋交易記錄", "2026年1月")))
    }

    @Test
    fun compressedWechatHasPriorityAndDoesNotInventRefunds() {
        val descriptions = listOf(
            "合成商户,1月2日13點5分,支出2.25元,已全額退款,按钮。",
            "退款-合成商户,1月2日12点8分,收入2.25元,按钮。",
            "转账-转给合成甲,1月2日12点1分,支出2元,对方已退还",
            "零钱充值,1月2日12点0分,收入10元",
            "合成商户,1月2日11点0分,支出0.00元"
        )
        val page = WeChatBillParser.parse(listOf("今天 10:10", "平铺行", "-5.00"), now, descriptions)
        val rows = page.rows.mapNotNull { it.capture }
        assertEquals(listOf(EXPENSE, INCOME, EXPENSE), rows.map { it.type })
        assertEquals(listOf(false, true, false), rows.map { it.isRefund })
        assertEquals(listOf("合成商户", "合成商户", "合成甲"), rows.map { it.merchantName })
        assertEquals(225L, rows.first().amountFen)
        assertEquals(5, page.pageMarkers.size)
    }

    @Test
    fun flatWechatKeepsSignedPaymentsAndRollsYearAtBeijingMidnight() {
        val page = WeChatBillParser.parse(
            listOf(
                "全部交易", "今天 13:00", "交通卡充值", "-10.50",
                "昨天 12:20", "合成乙", "+15.00",
                "12月31日 23:59", "合成店退款", "+10.50",
                "12月31日 23:50", "花呗还款", "-9.00"
            ),
            now
        )
        assertEquals(listOf(1050L, 1500L, 1050L), page.rows.map { it.capture?.amountFen })
        assertEquals(LocalDate.of(2025, 12, 31), page.rows.last().capture?.transactionDate)
        assertEquals(true, page.rows.last().capture?.isRefund)
        assertTrue(WeChatBillParser.parse(listOf("今天 12:00", "合成店", "12.00"), now).rows.isEmpty())
    }

    @Test
    fun flatWechatHandlesSplitTimeAndDoesNotMixAdjacentTitles() {
        val first = listOf("合成店", "今天", "13:00", "-8.00", "零钱充值", "今天 12:00", "-1.00")
        val second = listOf("合成店", "-8.00", "今天 13:00", "零钱充值", "-1.00", "今天 12:00")
        for (nodes in listOf(first, second)) {
            val capture = WeChatBillParser.parse(nodes, now).rows.single().capture
            assertEquals("合成店", capture?.merchantName)
            assertEquals(800L, capture?.amountFen)
        }
    }

    @Test
    fun alipayCompressedUsesDirectionBeforePositivePrincipalAndKeepsStatusMarkers() {
        val lines = listOf(
            "合成，商户，-1,234.56元，已全额退款，购物，，01-02 14:30",
            "合成退款，+2.31元，退款到账，，01-02 14:20",
            "余额宝收益，0.01元，，理财，，01-02 14:10",
            "公交卡充值,-2.00元,支付成功,01-02 14:05",
            "合成店，-0.00元，无实际扣款，，01-02 14:00",
            "合成店，-5元，交易关闭，，01-02 13:30",
            "余额宝转出，5元，，01-02 13:00"
        )
        val page = AlipayBillPageParser.parse(lines, now)
        assertEquals(lines.size, page.pageMarkers.size)
        assertTrue(page.pageMarkers.all { it.matches(Regex("[0-9a-f]{64}")) })
        val rows = page.rows.mapNotNull { it.capture }
        assertEquals(listOf(123456L, 231L, 1L, 200L), rows.map { it.amountFen })
        assertEquals(listOf(EXPENSE, INCOME, INCOME, EXPENSE), rows.map { it.type })
        assertFalse(rows.first().isRefund)
        assertTrue(rows[1].isRefund)
        val changed = lines.map { it.replace("已全额退款", "支付成功") }
        assertNotEquals(page.pageMarkers, AlipayBillPageParser.parse(changed, now).pageMarkers)
    }

    @Test
    fun alipayRecognizesNativeAndCompressedListsWithoutLiteralTitle() {
        for (header in listOf("收支分析", "篩選", "全部", "搜索交易記錄", "賬單")) {
            for (anchor in listOf("2026年1月", "支出￥10.00", "-8.00", "合成店,-2元,今天 12:00")) {
                assertTrue(AlipayBillPageParser.looksLikeBillPage(listOf(header, anchor)))
            }
            assertFalse(AlipayBillPageParser.looksLikeBillPage(listOf(header)))
        }
        assertFalse(AlipayBillPageParser.looksLikeBillPage(listOf("支付成功", "￥8.00")))
    }

    @Test
    fun alipayUnsignedMirrorNeverReplacesExplicitDirection() {
        for (price in listOf("支出8元", "-8.00", "￥-8.00", "收入8元", "+8.00")) {
            val nodes = listOf("合成店", price, "8.00", "今天 13:30")
            val row = AlipayBillPageParser.parse(nodes, now).rows.single().capture
            val type = if (price == "收入8元" || price == "+8.00") INCOME else EXPENSE
            assertEquals(price, type, row?.type)
            assertEquals(800L, row?.amountFen)
        }
    }

    @Test
    fun alipayUnsignedAmountsWithoutIncomeEvidenceAreNotReceipts() {
        val nodes = listOf("合成店", "8.00", "今天 13:30")
        assertTrue(AlipayBillPageParser.parse(nodes, now).rows.isEmpty())
        assertTrue(AlipayBillPageParser.parse(listOf(nodes.joinToString(",")), now).rows.isEmpty())
    }

    @Test
    fun alipayNativeTreatsMirroredAmountAsOneAndDropsUnsettledRows() {
        val lines = listOf(
            "账单", "支出100.00", "收入0.00", "会员充值", "-8.00", "支出8元", "花呗", "今天", "今天", "13:30",
            "合成店", "-3.00", "支出3元", "交易失败", "01-01", "1月1日", "11:20",
            "合成店退款", "+3.00", "收入3元", "退款成功", "12-31", "12月31日", "06:20",
            "信用卡还款", "-8.00", "支出8元", "12月30日", "10:00"
        )
        val page = AlipayBillPageParser.parse(lines, now)
        assertEquals(4, page.pageMarkers.size)
        assertEquals(listOf(800L, 300L), page.rows.map { it.capture?.amountFen })
        assertEquals(true, page.rows.last().capture?.isRefund)
    }
}
