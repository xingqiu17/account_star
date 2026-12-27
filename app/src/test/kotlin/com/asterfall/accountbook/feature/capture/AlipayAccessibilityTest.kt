package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.rule.AlipayResultExtractor
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlipayAccessibilityTest {
    private val pkg = AlipayResultExtractor.PACKAGE
    private val channel = CaptureChannel.ALIPAY_ACCESSIBILITY_V2
    private val enabled = AutoCaptureConfig(
        masterEnabled = true,
        alipayAccessibilityEnabled = true,
        sourceRevision = 12,
        sourceSince = mapOf(channel to 1L)
    )

    private fun frame() = AlipayFrame(1).apply {
        assertTrue(accept(1, pkg, false, false))
        assertTrue(append("支付成功\n7.50元\n完成", null, true))
    }

    @Test
    fun limitsInvalidateTheEntireFrameRatherThanUsingPrefix() {
        val nodes = frame()
        repeat(159) { assertTrue(nodes.accept(1, pkg, false, false)) }
        assertFalse(nodes.accept(1, pkg, false, false))
        assertTrue(nodes.result().isEmpty())
        val chars = frame()
        assertTrue(chars.append("甲".repeat(160), null, true))
        assertFalse(chars.append("乙".repeat(160), "丙", true))
        assertTrue(chars.result().isEmpty())
        val lines = frame()
        repeat(77) { assertTrue(lines.append("甲", null, true)) }
        assertEquals(80, lines.result().size)
        assertFalse(lines.append("乙", null, true))
        assertTrue(lines.result().isEmpty())
    }

    @Test
    fun staleWindowOtherPackageInputAndSensitiveDescriptionsDiscardEverything() {
        for (invalid in listOf<(AlipayFrame) -> Boolean>(
            { it.accept(2, pkg, false, false) },
            { it.accept(1, "other", false, false) },
            { it.accept(1, pkg, true, false) },
            { it.accept(1, pkg, false, true) },
            { it.append(null, "验证码", true) },
            { it.append("支付密码", null, false) },
            { it.append(null, "安全键盘", true) }
        )) {
            val frame = frame()
            assertFalse(invalid(frame))
            assertTrue(frame.result().isEmpty())
        }
        val split = frame()
        split.append("验证", "码", true)
        assertTrue(split.result().isEmpty())
    }

    @Test
    fun redrawAndTransientPopupKeepKeyButNewPageAndProcessChangeIt() {
        val tracker = AlipayPageTracker("session-one")
        val page = requireNotNull(tracker.window(1, "ResultActivity"))
        val result =
            requireNotNull(AlipayResultExtractor.extract(frame().result(), LocalDate.now()))
        val key = requireNotNull(tracker.eventKey(page, result))
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
        assertNull(tracker.window(2, "android.app.Dialog"))
        assertNull(tracker.window(2, null))
        assertEquals(key, tracker.eventKey(requireNotNull(tracker.window(1, null)), result))
        assertNotEquals(key, tracker.eventKey(page, result.copy(amountFen = 1)))
        tracker.consumed(key, result)
        assertNull(tracker.eventKey(page, result))
        tracker.window(1, "ScanActivity")
        assertNotEquals(page, tracker.window(1, "ResultActivity"))
        assertNotEquals(page, AlipayPageTracker("session-two").window(1, "ResultActivity"))
    }

    @Test
    fun samePageOffersOnlyNewEvidenceUnderTheOriginalKey() {
        val tracker = AlipayPageTracker("session")
        val page = requireNotNull(tracker.window(1, "ResultActivity"))
        val first = requireNotNull(AlipayResultExtractor.extract(frame().result(), LocalDate.now()))
        val key = requireNotNull(tracker.eventKey(page, first))
        tracker.consumed(key, first)
        val named = first.copy(merchantName = "测试店")
        assertEquals(key, tracker.eventKey(page, named))
        tracker.consumed(key, named)
        assertNull(tracker.eventKey(page, first))
        assertNull(tracker.eventKey(page, named))
        fun numbered(id: String) = requireNotNull(
            AlipayResultExtractor.extract(frame().result() + "订单号$id", LocalDate.now())
        )
        val order = numbered("ORDER-A")
        assertEquals(key, tracker.eventKey(page, order))
        tracker.consumed(key, order)
        assertNull(tracker.eventKey(page, order))
        assertNotEquals(key, requireNotNull(tracker.eventKey(page, numbered("ORDER-B"))))
    }

    @Test
    fun sameActivityReceiptCodeEndsSessionButLoadingAndIncompleteResultsDoNot() {
        val tracker = AlipayPageTracker("session")
        fun window() = requireNotNull(tracker.window(1, "ReceiveActivity"))
        val page = window()
        val receipt = requireNotNull(
            AlipayResultExtractor.extract(listOf("收款成功", "7.50元", "完成"), LocalDate.now())
        )
        val key = requireNotNull(tracker.eventKey(page, receipt))
        tracker.consumed(key, receipt)
        for (lines in listOf(
            emptyList(),
            listOf("加载中…"),
            listOf("请稍候", "完成"),
            listOf("收款成功", "付款方：测试甲"),
            listOf("付款方：测试甲", "完成"),
            listOf("7.50元", "完成")
        )) {
            assertFalse(AlipayResultExtractor.isNonResultPage(lines))
            assertNull(tracker.eventKey(window(), receipt))
        }
        assertTrue(AlipayResultExtractor.isNonResultPage(listOf("收款码")))
        tracker.onUnparsedFrame(page, listOf("收款码"))
        val next = window()
        assertNotEquals(page, next)
        assertNull(tracker.eventKey(page, receipt))
        val second = requireNotNull(tracker.eventKey(next, receipt))
        assertNotEquals(key, second)
        tracker.consumed(second, receipt)
        tracker.onUnparsedFrame(page, listOf("收款码"))
        assertNull(tracker.eventKey(window(), receipt))
    }

    private fun countOffers(result: List<String>, middle: List<String>): Int {
        val tracker = AlipayPageTracker("session")
        val keys = mutableSetOf<String>()
        for (lines in listOf(result, middle, result)) {
            val page = requireNotNull(tracker.window(1, "ResultActivity"))
            val entry = AlipayResultExtractor.extract(lines, LocalDate.now())
            if (entry == null) {
                tracker.onUnparsedFrame(page, lines)
                continue
            }
            tracker.eventKey(page, entry)?.let { key ->
                keys += key
                tracker.consumed(key, entry)
            }
        }
        return keys.size
    }

    @Test
    fun missingTitleDuringRefreshDoesNotReopenPayment() {
        val middle = listOf("7.50元", "收款方", "测试店", "完成")
        assertEquals(1, countOffers(listOf("支付成功") + middle, middle))
    }

    @Test
    fun missingAmountWithPaymentCodeValueDoesNotReopenPayment() {
        val payment = listOf("支付成功", "￥7.50", "付款方式", "付款码", "完成")
        val refresh = listOf("支付成功", "付款方式", "付款码", "完成")
        assertEquals(1, countOffers(payment, refresh))
        assertEquals(1, countOffers(payment, refresh.drop(1)))
        for (title in listOf("支付成功", "付款成功", "收款成功", "转账成功", "退款成功")) {
            assertEquals(title, 1, countOffers(payment, listOf("付款码", title, "完成")))
        }
        for (page in listOf("付款码", "扫一扫", "首页", "账单详情")) {
            assertEquals(page, 2, countOffers(payment, listOf(page)))
        }
    }

    @Test
    fun activeReceiptCodeEndsSessionEvenWhileReceiving() {
        val receipt = listOf("收款成功", "7.50元", "完成")
        assertEquals(2, countOffers(receipt, listOf("收款码", "正在收款")))
    }

    @Test
    fun backgroundConnectionAndSystemAccessAreAllRequired() {
        assertFalse(canScanAlipay(false, true) { error("不应检查授权") })
        assertFalse(canScanAlipay(true, false) { error("不应检查授权") })
        assertFalse(canScanAlipay(true, true) { false })
        assertTrue(canScanAlipay(true, true) { true })
    }

    @Test
    fun debounceRechecksRevisionSwitchesAndCancelsOnInterruption() = runTest {
        val queue = AlipayScanQueue(this)
        var scans = 0
        fun schedule(latest: AutoCaptureConfig?) = queue.schedule({ latest }) { scans++ }
        schedule(enabled)
        advanceUntilIdle()
        assertEquals(0, scans)
        queue.configure(enabled)
        schedule(enabled)
        advanceTimeBy(239)
        schedule(enabled)
        advanceTimeBy(239)
        assertEquals(0, scans)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, scans)
        for (invalid in listOf(
            enabled.copy(sourceRevision = 13),
            enabled.copy(masterEnabled = false),
            enabled.copy(alipayAccessibilityEnabled = false),
            null
        )) {
            schedule(invalid)
            advanceUntilIdle()
            schedule(enabled)
            queue.configure(invalid ?: AutoCaptureConfig())
            advanceUntilIdle()
            queue.configure(enabled)
        }
        schedule(enabled)
        queue.cancel()
        advanceUntilIdle()
        assertEquals(1, scans)
    }

    @Test
    fun accessibilityCannotTriggerNotificationReadOrDiagnostics() {
        val cursor = CaptureCatchUpCursor("test").configured(enabled, 1)
        assertEquals(setOf(channel), cursor.since.keys)
        assertFalse(cursor.hasNotificationSource())
        assertFalse(enabled.copy(notificationListenerEnabled = true).validSource(channel, 2))
        val both = enabled.copy(
            notificationListenerEnabled = true,
            alipayNotificationEnabled = true
        )
        assertTrue(cursor.configured(both, 2).hasNotificationSource())
    }
}
