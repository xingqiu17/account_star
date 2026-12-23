package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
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

class AccessibilityBillExtractorTest {
    private val extractor = AccessibilityBillExtractor
    private val wechat = AccessibilityBillExtractor.WECHAT
    private val alipay = AccessibilityBillExtractor.ALIPAY
    private val clock = Clock.fixed(Instant.parse("2026-12-24T00:00:00Z"), ZoneOffset.UTC)
    private val parser = CaptureMessageParser(LedgerCalendar(clock))

    private fun parse(pkg: String, vararg lines: String) =
        extractor.extract(pkg, lines.toList(), clock.millis())?.let(parser::parse)

    @Test
    fun channelsAreClosedUnlessAllSwitchesMatch() {
        val config =
            AutoCaptureConfig(
                masterEnabled = true,
                accessibilityEnabled = true,
                wechatAccessibilityEnabled = true
            )
        assertTrue(extractor.enabled(wechat, config))
        assertFalse(extractor.enabled(alipay, config))
        assertFalse(extractor.enabled(wechat, config.copy(masterEnabled = false)))
        assertFalse(extractor.enabled(wechat, config.copy(accessibilityEnabled = false)))
        assertNull(extractor.extract("other", listOf("支付成功", "12元"), clock.millis()))
    }

    @Test
    fun realResultHeadingsKeepAmountsAndMerchantThroughDomainParser() {
        val paid = requireNotNull(parse(wechat, "返回", "支付成功", "￥", "28.50", "商户", "测试店"))
        assertEquals(CaptureChannel.WECHAT_ACCESSIBILITY, paid.channel)
        assertEquals(EXPENSE, paid.type)
        assertEquals(2850L, paid.amountFen)
        assertEquals("测试店", paid.name)
        val detail = requireNotNull(parse(alipay, "账单详情", "-¥12.50"))
        assertEquals(CaptureChannel.ALIPAY_ACCESSIBILITY, detail.channel)
        assertEquals(EXPENSE, detail.type)
        assertEquals(1250L, detail.amountFen)
        listOf("已收款", "收款到账", "已存入零钱", "退款到账", "红包结果\n已领取红包").forEach {
            assertEquals(it, INCOME, parse(wechat, it, "8.50元")?.type)
        }
        assertEquals(EXPENSE, parse(alipay, "转账结果", "转账成功", "12元")?.type)
        assertEquals(INCOME, parse(alipay, "收款到账", "12元")?.type)
        assertEquals(INCOME, parse(alipay, "退款到账", "12元")?.type)
    }

    @Test
    fun chatHomeBalancesAndUnsettledOrExcludedMovementsDoNotPost() {
        listOf("聊天", "测试联系人", "首页", "朋友圈", "通讯录", "余额", "群聊").forEach {
            assertNull(extractor.extract(wechat, listOf(it, "支付成功", "20元"), clock.millis()))
        }
        listOf("按住说话", "发送消息", "交易失败", "待支付", "处理中").forEach {
            assertNull(extractor.extract(alipay, listOf("支付成功", "20元", it), clock.millis()))
        }
        assertNull(parse(wechat, "支付成功"))
        assertNull(parse(wechat, "账单详情", "余额50元"))
        assertNull(parse(alipay, "支付成功", "信用卡还款", "10元"))
        assertNull(parse(alipay, "支付成功", "信用卡", "还款", "10元"))
        assertNull(parse(alipay, "支付成功", "-￥12.50", "花呗", "自动还款"))
        assertNull(parse(alipay, "账单详情", "-￥12.50", "转账到本人银行卡"))
        assertNull(parse(alipay, "账单详情", "-￥12.50", "交易状态", "已关闭"))
        assertNull(parse(alipay, "账单详情", "-￥12.50", "失败"))
        assertNull(parse(alipay, "账单详情", "-￥12.50", "交易状态", "未知状态"))
        assertEquals(
            1250L,
            parse(alipay, "账单详情", "-￥12.50", "交易状态", "支付成功")?.amountFen
        )
        assertNull(parse(wechat, "付款成功", "USD 10", "折合人民币71元"))
    }

    @Test
    fun pageTrackerKeepsStableKeyAcrossProgressiveLoadAndResetsAfterLeaving() {
        val tracker = AccessibilityPageTracker()
        val first = requireNotNull(
            tracker.accept(
                alipay,
                10,
                extractor.extract(alipay, listOf("支付成功", "￥28.50"), clock.millis())
            )
        )
        assertNull(
            tracker.accept(
                alipay,
                10,
                extractor.extract(alipay, listOf("支付成功", "￥28.50"), clock.millis() + 500)
            )
        )
        val enriched = requireNotNull(
            tracker.accept(
                alipay,
                10,
                extractor.extract(
                    alipay,
                    listOf("支付成功", "￥28.50", "商户", "测试店"),
                    clock.millis() + 2000
                )
            )
        )
        assertEquals(first.stableEventKey, enriched.stableEventKey)

        // 离开结果页后再次进入同金额结果页应分配新事件键。
        assertNull(tracker.accept(alipay, 10, null))
        val next = requireNotNull(
            tracker.accept(
                alipay,
                10,
                extractor.extract(alipay, listOf("支付成功", "￥28.50"), clock.millis() + 5000)
            )
        )
        assertFalse(first.stableEventKey == next.stableEventKey)
    }
}
