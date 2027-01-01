package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator.Step
import com.asterfall.accountbook.domain.rule.WeChatPageParser
import com.asterfall.accountbook.domain.rule.WeChatTextNormalizer
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeChatPageParserTest {
    private val parser = WeChatPageParser()
    private val now = Instant.parse("2026-03-03T04:00:00Z").toEpochMilli()
    private val packet = listOf("微信紅包", "￥1.03", "Weixin Pay", "确认支付")
    private val success = listOf("付款成功", "¥ 1.03")

    @Test
    fun compactSocialCheckoutRequiresMatchingSuccessEvidence() {
        val compact = listOf("向合成甲轉賬", "￥0.01", "Weixin Pay")
        assertNull(parser.onPage(compact, now))
        assertNull(parser.onPage(listOf("聊天訊息", "微信轉賬", "你建立了一筆轉賬"), now + 1))
        val paid = requireNotNull(parser.onToast("轉賬成功", now + 2))
        assertEquals("合成甲", paid.structured?.merchantName)
        assertEquals(1L, paid.structured?.amountFen)
        assertNull(parser.onToast("轉賬成功", now + 3))
        parser.onPage(listOf("微信紅包", "￥1.20", "Weixin Pay"), now + 4)
        assertEquals(120L, parser.onToast("已傳送", now + 5)?.structured?.amountFen)
        parser.onPage(listOf("向合成乙转账", "¥ 3.00", "付款方式", "零钱", "付款"), now + 6)
        assertEquals(300L, parser.onToast("付款成功", now + 7)?.structured?.amountFen)
    }

    @Test
    fun splitMoneyAndDiscountsDoNotHideTheActualPayment() {
        val page = listOf("扣款成功", "合成店", "原价", "￥20.00", "优惠", "￥2", "实付金额", "￥", "18.00")
        assertEquals(1800L, parser.onPage(page, now)?.structured?.amountFen)
        assertNull(parser.onPage(page + "实付金额：￥19", now))
        val split = listOf("已支付", "￥", "1.20", "完成")
        assertEquals(120L, parser.onPage(split, now)?.structured?.amountFen)
        assertNull(parser.onPage(listOf("已支付", "￥1.20", "记账日报"), now))
        assertNull(parser.onPage(listOf("可按住 轉為文字", "支付成功", "¥1.20"), now))
    }

    @Test
    fun traditionalCharactersAndCardCheckoutAreSupported() {
        assertEquals("转账给张三 账单详情 零钱通", WeChatTextNormalizer.normalize("轉賬給張三 帳單詳情 零錢通"))
        val card = listOf("向測試甲轉賬", "¥1.03", "付款方式", "銀行儲蓄卡(1234)", "確認付款")
        assertNull(parser.onPage(card, now))
        val token = requireNotNull(parser.pending).stableEventKey
        val paid = requireNotNull(parser.onPage(success, now + 100))
        assertEquals(CaptureChannel.WECHAT_ACCESSIBILITY_PAGE, paid.channel)
        assertEquals(token, paid.stableEventKey)
        assertEquals(103L, paid.structured?.amountFen)
        assertEquals(EXPENSE, paid.structured?.type)
        assertEquals("测试甲", paid.structured?.merchantName)
        assertNull(parser.onToast("支付成功", now + 101))
    }

    @Test
    fun chatAloneCannotClaimAndOnlyAnExplicitToastCanConsumeOnce() {
        assertNull(parser.onToast("已发送", now))
        parser.onPage(packet, now)
        assertNull(parser.onPage(listOf("返回聊天窗", "微信红包"), now + 1))
        assertNull(parser.onPage(listOf("聊天訊息", "支付成功", "¥1.03"), now + 2))
        assertNull(parser.onToast("发送中", now + 3))
        val signal = requireNotNull(parser.onToast("已傳送", now + 15_000, "合成甲"))
        assertEquals("合成甲", signal.structured?.merchantName)
        assertNull(parser.onToast("付款成功", now + 15_000))
        assertNull(parser.pending)
    }

    @Test
    fun chatBodyNeverProvidesSuccessEvidence() {
        for (label in listOf("聊天信息", "聊天详情", "聊天讯息", "按住说话", "按住 说话", "切换语音", "切换键盘", "更多功能按钮")) {
            assertNull(label, parser.onPage(listOf(label, "支付成功", "¥1.03", "明天见"), now))
        }
    }

    @Test
    fun explicitTransferAllowsReturnToChatButton() {
        val signal = parser.onPage(listOf("转账成功", "¥1.03", "返回聊天窗"), now)
        assertEquals(EXPENSE, signal?.structured?.type)
        assertEquals(103L, signal?.structured?.amountFen)
    }

    @Test
    fun paymentBrandIsNotAMerchantAcrossReceiptRefreshes() {
        for (brand in listOf("Weixin Pay", "WeChat Pay", "WEIXIN PAY", "wechat pay")) {
            val parser = WeChatPageParser()
            val receipt = listOf("支付成功", "￥1.03", brand)
            val original = requireNotNull(parser.onPage(receipt, now))
            assertNull(brand, requireNotNull(original.structured).merchantName)
            assertNull(parser.onPage(receipt.drop(1), now + 1))
            val enriched = requireNotNull(parser.onPage(receipt + "合成店", now + 2))
            assertEquals(brand, original.stableEventKey, enriched.stableEventKey)
            assertEquals("合成店", enriched.structured?.merchantName)
        }
    }

    @Test
    fun brandWithoutSuccessTitleCannotRestartCheckout() {
        val receipt = listOf("支付成功", "￥1.03", "付款方式", "银行卡", "Weixin Pay")
        val original = requireNotNull(parser.onPage(receipt, now))
        assertNull(parser.onPage(receipt.drop(1), now + 1))
        assertEquals(original.stableEventKey, parser.onPage(receipt, now + 2)?.stableEventKey)
        assertNull(parser.pending)
    }

    @Test
    fun missingSuccessTitleWithAmountAndMethodDoesNotRestartCheckout() {
        val receipt = listOf("支付成功", "￥1.03", "付款方式", "银行卡")
        val original = requireNotNull(parser.onPage(receipt, now))
        assertNull(parser.onPage(receipt.drop(1), now + 1))
        assertEquals(original.stableEventKey, parser.onPage(receipt, now + 2)?.stableEventKey)
        assertNull(parser.pending)
        assertNull(parser.onPage(receipt.drop(1), now + 3))
        assertNull(parser.onToast("支付成功", now + 4))
    }

    @Test
    fun todayTransferAndOtherReopenedDetailsCannotClaimSuccess() {
        for (title in listOf("转账详情", "紅包詳情", "收款详情", "付款详情", "支付详情", "账单详情", "交易详情", "轉帳詳情")) {
            parser.onPage(packet, now)
            assertNull(title, parser.onPage(listOf(title, "已收款", "￥1.03", "今天 11:59"), now))
            assertNull(parser.pending)
        }
    }

    @Test
    fun incompleteCheckoutRefreshKeepsConfirmedKey() {
        val original = requireNotNull(parser.onPage(success, now))
        assertNull(parser.onPage(listOf("付款方式", "银行卡"), now + 1))
        assertEquals(original.stableEventKey, parser.onPage(success, now + 2)?.stableEventKey)
        assertNull(parser.onPage(listOf("处理中"), now + 3))
        assertEquals(original.stableEventKey, parser.onPage(success, now + 4)?.stableEventKey)
    }

    @Test
    fun repeatedCheckoutDoesNotExtendTheClaimWindow() {
        parser.onPage(packet, now)
        parser.onPage(packet, now + 10_000)
        assertNull(parser.onToast("已發送", now + 15_001))
        parser.onPage(packet, now)
        assertNull(parser.onToast("已发送", now - 1))
        parser.onPage(packet, now)
        parser.clear()
        assertNull(parser.onToast("转账成功", now + 1))
    }

    @Test
    fun editOrFailureImmediatelyInvalidatesCheckout() {
        for (label in listOf("塞钱进红包", "放錢進紅包", "添加轉賬說明", "支付失败", "已取消")) {
            parser.onPage(packet, now)
            assertTrue(label, parser.cancelIfNeeded(listOf(label)))
            assertNull(parser.pending)
            assertNull(parser.onToast("转账成功", now + 1))
        }
    }

    @Test
    fun refreshEnrichesSameKeyAndNextCheckoutCreatesANewKey() {
        val initial = requireNotNull(parser.onPage(success, now))
        val named = success + listOf("商户名称：合成店", "付款方式", "银行卡")
        val enriched = requireNotNull(parser.onPage(named, now + 1))
        assertEquals(initial.stableEventKey, enriched.stableEventKey)
        assertEquals("合成店", enriched.structured?.merchantName)
        assertEquals(initial.timestampMillis, enriched.timestampMillis)
        parser.onPage(packet, now + 2)
        val next = requireNotNull(parser.onToast("付款成功", now + 3))
        assertNotEquals(initial.stableEventKey, next.stableEventKey)
        assertEquals(next.stableEventKey, parser.onPage(named, now + 4)?.stableEventKey)
    }

    @Test
    fun todayHistoryAndUnsettledPagesNeverPass() {
        val anchors = listOf(
            "账单详情", "交易详情", "查看往来记录", "对此订单有疑问", "常见问题", "账单分类", "申请电子凭证", "全部账单",
            "交易詳情", "2026/03/02 17:00", "微信零錢提現", "花呗还款", "处理中", "支付失败", "免押", "冻结"
        )
        for (anchor in anchors) {
            parser.onPage(packet, now)
            assertNull(anchor, parser.onPage(success + listOf("2026/03/03 11:59", anchor), now))
            assertNull(parser.pending)
        }
        assertNull(parser.onPage(listOf("支付成功", "￥0.00"), now))
        assertNull(parser.onPage(success + "￥2.00", now))
        assertNull(parser.onPage(listOf("支付成功", "手续费", "￥2.00"), now))
    }

    @Test
    fun combinedHeadlineAndSplitMerchantNeedExplicitAmount() {
        val inline = parser.onPage(listOf("支付成功 ￥1.03", "合成店", "付款方式", "零钱"), now)
        assertEquals("合成店", inline?.structured?.merchantName)
        assertEquals(103L, inline?.structured?.amountFen)
        assertNull(parser.onPage(listOf("支付成功", "银行卡", "1234"), now))
    }

    @Test
    fun settledIncomeAndRefundUseCorrectDirection() {
        val receipt = parser.onPage(listOf("收款成功", "转账人：合成乙", "￥3"), now)
        assertEquals(INCOME, receipt?.structured?.type)
        assertEquals("合成乙", receipt?.structured?.merchantName)
        val red = parser.onPage(listOf("紅包領取成功", "已存入零錢", "合成丙的紅包", "￥3"), now)
        assertEquals(INCOME, red?.structured?.type)
        assertEquals("合成丙", red?.structured?.merchantName)
        val refund = parser.onPage(listOf("退款到账", "￥1.03"), now)
        assertEquals(true, refund?.structured?.isRefund)
        assertEquals(INCOME, refund?.structured?.type)
    }

    @Test
    fun miniProgramMerchantDoesNotRejectBillOrMasqueradeAsSystemControls() {
        val row = "合成店小程序,今天 10:00,支出1元"
        val bill = listOf("账单", "全部交易", "3月", "支出￥1.00", row)
        assertEquals(Step.ARRIVED, WeChatNavNavigator().next(bill))
        assertEquals(Step.ARRIVED, WeChatNavNavigator().next(bill + "小程序"))
        assertEquals(Step.WAIT, WeChatNavNavigator().next(listOf(row)))
        for (label in listOf("小程序", "重新进入小程序", "添加到我的小程序", "关于小程序", "转发给朋友")) {
            val page = listOf("微信", "发现", "我", label)
            assertEquals(label, Step.REJECT, WeChatNavNavigator().next(page))
        }
    }

    @Test
    fun profileWithoutMainTabsNeverSelectsPay() {
        val labels = listOf("收藏", "设置", "支付")
        assertEquals(Step.WAIT, WeChatNavNavigator().next(labels))
        assertEquals(Step.WAIT, WeChatNavNavigator().next(labels + listOf("微信", "我")))
    }

    @Test
    fun weakNoisyAndOutOfOrderNavTargetsNeverTriggerClicks() {
        val chat = listOf("聊天信息", "账单", "全部交易,按钮。点按两次即可激活")
        assertEquals(Step.REJECT, WeChatNavNavigator().next(chat))
        for (weak in listOf(listOf("服务", "收藏"), listOf("钱包", "收付款"), listOf("账单", "银行卡"))) {
            assertTrue(WeChatNavNavigator().next(weak) in setOf(Step.WAIT, Step.REJECT))
        }
        for (noise in listOf("小程序", "聊天信息", "按住 说话", "账单", "交易详情")) {
            val profile = listOf("收藏", "表情", "服务", noise)
            assertEquals(Step.REJECT, WeChatNavNavigator().next(profile))
        }
        val nav = WeChatNavNavigator()
        assertEquals(Step.ME, nav.next(listOf("微信", "发现", "我")))
        assertEquals(Step.REJECT, nav.next(listOf("银行卡", "零钱", "账单")))
        val wallet = listOf("收付款", "银行卡", "零钱", "账单")
        assertEquals(Step.REJECT, WeChatNavNavigator().next(wallet))
    }

    @Test
    fun navigationNeedsPageEvidenceAndDoesNotRepeatClicks() {
        val nav = WeChatNavNavigator()
        for (label in listOf("我", "服务", "钱包", "账单", "全部交易")) {
            assertTrue(WeChatNavNavigator().next(listOf(label)) in setOf(Step.WAIT, Step.REJECT))
        }
        assertEquals(Step.WAIT, nav.next(listOf("我", "通訊錄")))
        assertEquals(Step.ME, nav.next(listOf("我", "通訊錄", "发现", "微信")))
        assertEquals(Step.WAIT, nav.next(listOf("微信", "发现", "我")))
        val profile = listOf("支付", "收藏", "设置", "微信", "通讯录", "发现", "我")
        assertEquals(Step.WAIT, nav.next(profile))
        assertEquals(Step.SERVICES, nav.next(profile) { true })
        assertEquals(Step.WALLET, nav.next(listOf("錢包", "收付款", "金融理财")))
        assertEquals(Step.BILL, nav.next(listOf("賬單", "零錢", "银行卡")))
        assertEquals(Step.WAIT, nav.next(listOf("服务", "收藏")))
        assertEquals(Step.ARRIVED, nav.next(listOf("全部交易", "筛选")))
    }
}
