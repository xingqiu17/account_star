package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator
import com.asterfall.accountbook.domain.rule.WeChatNavNavigator.Step
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BillAccessibilityGuardTest {
    @Test
    fun everyGateIsRequiredAndOnlyKnownForegroundWindowsPass() {
        assertTrue(BillGuard.allowed(true, true, false))
        assertFalse(BillGuard.allowed(true, true, true))
        assertFalse(BillGuard.allowed(true, false, false))
        assertFalse(BillGuard.allowed(false, true, false))
        for (provider in BillSyncProvider.entries) {
            val pkg = provider.targetPackage
            assertTrue(BillGuard.matches(pkg, pkg, 3, 3))
            assertFalse(BillGuard.matches(pkg, pkg, 4, 3))
            assertFalse(BillGuard.matches(pkg, null, 3, 3))
            assertFalse(BillGuard.matches(pkg, pkg, -1, null))
        }
        assertFalse(BillGuard.matches(WECHAT_PACKAGE, ALIPAY_PACKAGE, 1, 1))
        assertFalse(BillGuard.matches("other", "other", 1, 1))
    }

    @Test
    fun aConfirmedNavigationAllowsOneWindowJumpButScrollingDoesNot() {
        val window = BillWindow()
        window.observe(7)
        assertFalse(window.permits(8))
        window.expectNavigation()
        window.observe(7)
        window.observe(8)
        assertFalse(window.permits(9))
        window.expectNavigation()
        window.arrived()
        assertFalse(window.permits(9))
        assertFalse(window.permits(-1))
        window.reset()
        window.observe(10)
        assertEquals(10, window.pinned)
    }

    @Test
    fun interruptStopsWorkWithoutUnregisteringOrCancellingConfigObserver() {
        val connection = ListenerConnection<String>()
        val token = connection.connect("service")
        var halted = 0
        val binding = BillServiceBinding({ halted++ }, { connection.disconnect("service") })
        val observer = Job()
        binding.observer = observer
        binding.onInterrupt()
        assertEquals(1, halted)
        assertTrue(observer.isActive)
        assertEquals(token, connection.generation)
        assertTrue(connection.connected.value)
        binding.disconnect()
        assertTrue(observer.isCancelled)
        assertFalse(connection.connected.value)
    }

    @Test
    fun decoratedWalletButtonRequiresTheWalletAndAnActionableTopTarget() {
        val frame = BillFrame(1)
        val bill = ScreenLabel(150, 120, "賬單，按鈕。點按兩次即可激活")
        frame.add(bill, true, clickable = true)
        frame.add(ScreenLabel(100, 300, "零錢 ¥1.00"), false)
        frame.add(ScreenLabel(100, 400, "銀行卡"), false)
        assertEquals(Step.BILL, frame.navigationStep(WeChatNavNavigator(), 1000))
        assertEquals(bill, frame.navigationTarget(Step.BILL, 1000))
        assertNull(frame.navigationTarget(Step.BILL, 300))
    }

    @Test
    fun tabBarAndBillButtonRequireUniqueActionableTargetsInCorrectRegions() {
        val frame = BillFrame(1)
        frame.add(ScreenLabel(30, 900, "微信"), false)
        frame.add(ScreenLabel(80, 900, "通讯录"), false)
        val me = ScreenLabel(180, 900, "我")
        frame.add(me, true)
        assertNull(frame.navigationTarget(Step.ME, 1000))
        frame.add(me, false, clickable = true)
        assertEquals(me, frame.navigationTarget(Step.ME, 1000))
        assertNull(frame.navigationTarget(Step.ME, 2000))
        val bill = ScreenLabel(150, 120, "账单")
        frame.add(bill, false, clickable = true)
        assertEquals(bill, frame.navigationTarget(Step.BILL, 1000))
        assertNull(frame.navigationTarget(Step.BILL, 300))
        frame.add(bill.copy(y = 450), true, clickable = true)
        assertNull(frame.navigationTarget(Step.BILL, 1000))
    }

    @Test
    fun payTapRequiresClickableUpperTargetAndAlignedMainTabs() {
        fun frame(tabY: Int?, payY: Int = 350, clickable: Boolean = true): BillFrame {
            val frame = BillFrame(1)
            frame.add(ScreenLabel(30, 500, "收藏"), false)
            frame.add(ScreenLabel(30, 650, "设置"), false)
            frame.add(ScreenLabel(30, payY, "支付"), false, clickable)
            if (tabY != null) {
                listOf("微信", "通讯录", "发现").forEachIndexed { index, text ->
                    frame.add(ScreenLabel(30 + index * 50, tabY, text), false)
                }
            }
            return frame
        }
        val unsafe = listOf(frame(null), frame(450), frame(900, 900), frame(900, clickable = false))
        for (page in unsafe) {
            assertEquals(Step.WAIT, page.navigationStep(WeChatNavNavigator(), 1000))
            assertNull(page.navigationTarget(Step.SERVICES, 1000))
        }
        val profile = frame(900)
        assertEquals(Step.SERVICES, profile.navigationStep(WeChatNavNavigator(), 1000))
        assertEquals("支付", profile.navigationTarget(Step.SERVICES, 1000)?.text)
        profile.add(ScreenLabel(25, 70, "小程序"), true)
        assertEquals(Step.REJECT, profile.navigationStep(WeChatNavNavigator(), 1000))
    }

    @Test
    fun alipayLaunchFallsBackOnlyWhenDeepLinkUnavailable() {
        val launches = mutableListOf<String>()
        launchBillApp(BillSyncProvider.ALIPAY, { launches += "link" }, launches::add)
        launchBillApp(BillSyncProvider.ALIPAY, { throw SecurityException() }, launches::add)
        launchBillApp(BillSyncProvider.WECHAT, { error("微信不走深链") }, launches::add)
        assertEquals(listOf("link", ALIPAY_PACKAGE, WECHAT_PACKAGE), launches)
        assertTrue(billPage(BillSyncProvider.ALIPAY, listOf("搜索交易記錄", "3月", "-1.00")))
    }

    @Test
    fun sensitiveAndOversizeFramesFailClosed() {
        listOf("支付密码", "人脸验证", "验证指纹", "安全提示", "Face ID", "密码输入框").forEach {
            assertFalse(BillGuard.safe(it))
        }
        assertTrue(BillGuard.safe("支付成功"))
        assertFalse(BillGuard.safe("a".repeat(513)))
        assertTrue(BillGuard.withinLimit(45, 2500))
        assertFalse(BillGuard.withinLimit(46, 1))
        assertFalse(BillGuard.withinLimit(1, 2501))
    }

    @Test
    fun mirroredCoordinatesCollapseButEqualPaymentsOnDifferentRowsRemain() {
        val frame = BillFrame(1)
        val label = ScreenLabel(30, 40, "合成行")
        frame.add(label, false)
        frame.add(label, true)
        frame.add(label.copy(y = 60), true)
        assertEquals(listOf("合成行", "合成行"), frame.lines)
        assertEquals(frame.lines, frame.rows)
        assertFalse(label.toString().contains(label.text))
        assertFalse(frame.unchanged(BillFrame(2)))
    }

    @Test
    fun normalizedGestureResizesAndAlipayUsesAShorterSlowerScroll() {
        val wechat = RpaGesture.scrollWechat
        val alipay = RpaGesture.scrollAlipay
        assertTrue(alipay.duration > wechat.duration)
        assertTrue(alipay.from - alipay.to in 0f..(wechat.from - wechat.to))
        val tap = RpaGesture.tap(ScreenLabel(50, 150, "我"), 100, 200)
        assertEquals(tap, RpaGesture.tap(ScreenLabel(100, 300, "我"), 200, 400))
        assertTrue(runCatching { Stroke(1.01f, 0f, 1f, 1) }.isFailure)
        assertFalse(billPage(BillSyncProvider.WECHAT, listOf("账单")))
        assertFalse(billPage(BillSyncProvider.ALIPAY, listOf("筛选")))
        assertTrue(isToast("android.widget.Toast"))
        assertFalse(isToast("android.app.Notification"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WeChatRealtimeTest {
    private val dispatcher = StandardTestDispatcher()
    private val saved = mutableListOf<RawCaptureSignal>()
    private var lines = listOf("微信红包", "￥1.03", "Weixin Pay", "确认支付")
    private var live = true
    private val realtime = WeChatRealtime({ live }, ::frame, { saved += it }, dispatcher)

    private fun frame(id: Int): BillFrame {
        val frame = BillFrame(id)
        lines.forEachIndexed { index, line -> frame.add(ScreenLabel(1, index, line), false) }
        return frame
    }

    @Before
    fun setup() = Dispatchers.setMain(dispatcher)

    @After
    fun close() = Dispatchers.resetMain()

    private fun listen(block: suspend TestScope.() -> Unit) = runTest {
        try {
            block()
        } finally {
            realtime.clear()
        }
    }

    @Test
    fun frequentRefreshStillPairsCompactCheckoutWithSuccessToast() = listen {
        lines = listOf("向合成甲转账", "￥1.00", "Weixin Pay")
        repeat(6) {
            realtime.refresh(1, emptyList())
            advanceTimeBy(50)
        }
        lines = listOf("聊天信息")
        realtime.successToast("转账成功")
        runCurrent()
        assertEquals(100L, saved.single().structured?.amountFen)
    }

    @Test
    fun chatCannotClaimButOneToastCanAndRefreshReusesKey() = listen {
        realtime.refresh(1, emptyList())
        advanceTimeBy(121)
        lines = listOf("返回聊天窗")
        realtime.refresh(1, emptyList())
        advanceTimeBy(121)
        assertTrue(saved.isEmpty())
        repeat(2) { realtime.successToast("付款成功") }
        runCurrent()
        assertEquals(1, saved.size)
        lines = listOf("付款成功", "¥1.03")
        realtime.refresh(1, emptyList())
        advanceTimeBy(119)
        assertEquals(1, saved.size)
        advanceTimeBy(2)
        assertEquals(saved.first().stableEventKey, saved.last().stableEventKey)
        assertEquals(2, saved.size)
    }

    @Test
    fun chatBodyIsIgnoredAndIntermediateFramesPreserveThePayment() = listen {
        val receipt = listOf("转账成功", "¥1.03", "返回聊天窗")
        val chat = listOf("聊天信息", "支付成功", "¥1.03", "明天见")
        for (page in listOf(chat, receipt, listOf("付款方式", "银行卡"), receipt)) {
            lines = page
            realtime.refresh(1, emptyList())
            advanceTimeBy(121)
        }
        assertEquals(2, saved.size)
        assertEquals(saved.first().stableEventKey, saved.last().stableEventKey)
        assertNull(saved.first().structured?.merchantName)
    }

    @Test
    fun transientEditOrCancelClearsBeforeDebounceAndWindowChangeDropsToken() = listen {
        for (anchor in listOf("塞钱进红包", "添加转账说明", "交易取消", "支付失败")) {
            realtime.refresh(1, emptyList())
            advanceTimeBy(121)
            realtime.refresh(1, listOf(anchor))
            realtime.successToast("已发送")
            runCurrent()
        }
        realtime.refresh(1, emptyList())
        advanceTimeBy(121)
        realtime.refresh(2, emptyList())
        realtime.successToast("已发送")
        runCurrent()
        assertTrue(saved.isEmpty())
    }

    @Test
    fun losingAccessBetweenScheduleAndReadDropsWholeQueue() = listen {
        realtime.refresh(1, emptyList())
        advanceTimeBy(121)
        realtime.successToast("支付成功")
        live = false
        runCurrent()
        live = true
        realtime.successToast("支付成功")
        runCurrent()
        assertTrue(saved.isEmpty())
    }
}
