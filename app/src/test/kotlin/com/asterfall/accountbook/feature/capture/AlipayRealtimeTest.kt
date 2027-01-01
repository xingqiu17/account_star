package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.result.AppError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlipayRealtimeTest {
    private val dispatcher = StandardTestDispatcher()
    private val saved = mutableListOf<RawCaptureSignal>()
    private var live = true
    private val result = listOf("转账成功￥1.00", "转账成功", "1.00", "完成", "回首页")
    private var lines = result
    private var outcome: AutoCaptureOutcome = AutoCaptureOutcome.DuplicateSkipped
    private val realtime = AlipayRealtime({ live }, ::frame, { record(it) }, dispatcher)

    private fun record(signal: RawCaptureSignal): AutoCaptureOutcome {
        saved += signal
        return outcome
    }

    private fun frame(window: Int) = BillFrame(window).also { frame ->
        lines.forEachIndexed { i, text -> frame.add(ScreenLabel(1, i, text), false) }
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
    fun continuousRefreshCannotStarveResultOrDuplicateIt() = listen {
        repeat(12) {
            realtime.refresh(1)
            advanceTimeBy(80)
        }
        assertEquals(1, saved.size)
        advanceTimeBy(250)
        assertEquals(1, saved.size)
    }

    @Test
    fun earlyHintBeforeTheAmountStillReadsTheSettledFrame() = listen {
        lines = listOf("转账成功")
        realtime.refresh(1, lines)
        advanceTimeBy(80)
        assertTrue(saved.isEmpty())
        lines = result
        advanceTimeBy(250)
        assertEquals(1, saved.size)
    }

    @Test
    fun quickReturnUsesTheCompleteWindowAndNeverTheEventAlone() = listen {
        lines = listOf("支付成功", "￥1.00", "返回应用")
        realtime.refresh(1, listOf("支付成功"))
        advanceTimeBy(80)
        realtime.clear()
        assertEquals(1, saved.size)
        lines = listOf("订单详情", "￥1.00")
        realtime.refresh(2, listOf("支付成功￥1.00"))
        advanceTimeBy(300)
        assertEquals(1, saved.size)
    }

    @Test
    fun backgroundNotificationsDoNotEndEitherForegroundSession() = listen {
        val config = AutoCaptureConfig(
            masterEnabled = true,
            accessibilityEnabled = true,
            wechatAccessibilityEnabled = true,
            alipayAccessibilityEnabled = true
        )
        realtime.refresh(1)
        advanceTimeBy(241)
        config.routeRealtime(WECHAT_PACKAGE, true, {}) { if (!it) realtime.clear() }
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(1, saved.size)
        var cleared = false
        config.routeRealtime(ALIPAY_PACKAGE, true, { cleared = !it }) {}
        assertFalse(cleared)
    }

    @Test
    fun partialEventsAndIncompleteFramesKeepConsumedPageUntilConfirmedExit() = listen {
        realtime.refresh(1)
        advanceTimeBy(241)
        realtime.refresh(1, listOf("确认支付"))
        advanceTimeBy(241)
        for (fragment in listOf("转账金额", "付款金额", "转账给")) {
            lines = listOf(fragment)
            realtime.refresh(1, lines)
            advanceTimeBy(241)
            lines = result
            realtime.refresh(1)
            advanceTimeBy(241)
        }
        lines = result + "确认转账"
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(1, saved.size)
        lines = listOf("立即付款")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(2, saved.size)
        assertNotEquals(saved.first().stableEventKey, saved.last().stableEventKey)
    }

    @Test
    fun fieldOnlyFirstFrameAllowsRealNameOnSameKey() = listen {
        lines = result + listOf("收款方", "转账说明")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result + listOf("收款方", "到账时间")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result + listOf("收款方", "测试收款方")
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(2, saved.size)
        assertEquals(null, saved.first().structured?.merchantName)
        assertEquals("测试收款方", saved.last().structured?.merchantName)
        assertEquals(saved.first().stableEventKey, saved.last().stableEventKey)
    }

    @Test
    fun nextEqualTransferAfterEditorGetsNewKey() = listen {
        lines = result + listOf("收款方", "测试收款方甲")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = listOf("转账金额", "确认转账")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result + listOf("收款方", "测试收款方乙")
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(2, saved.size)
        assertNotEquals(saved.first().stableEventKey, saved.last().stableEventKey)
    }

    @Test
    fun ignoredAndFailedWritesRetrySameKeyUntilConsumed() = listen {
        for (next in listOf(
            AutoCaptureOutcome.Ignored,
            AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE),
            AutoCaptureOutcome.DuplicateSkipped,
            AutoCaptureOutcome.DuplicateSkipped
        )) {
            outcome = next
            realtime.refresh(1)
            advanceTimeBy(241)
        }
        assertEquals(3, saved.size)
        assertEquals(1, saved.map { it.stableEventKey }.distinct().size)
    }

    @Test
    fun emptyCounterpartyUpgradesInPlace() = listen {
        lines = listOf("转账成功￥1.00", "转账成功", "1.00", "收款方", "付款方式", "账户余额", "完成")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = lines.toMutableList().apply { add(4, "测试收款方") }
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(2, saved.size)
        assertEquals(null, saved.first().structured?.merchantName)
        assertEquals("测试收款方", saved.last().structured?.merchantName)
        assertEquals(saved.first().stableEventKey, saved.last().stableEventKey)
    }

    @Test
    fun debounceAndUpgradeOnlyNewEvidenceUntilLeaving() = listen {
        realtime.refresh(1)
        advanceTimeBy(120)
        realtime.refresh(1)
        advanceTimeBy(239)
        assertTrue(saved.isEmpty())
        advanceTimeBy(2)
        val first = saved.single()
        assertEquals(CaptureChannel.ALIPAY_ACCESSIBILITY_V2, first.channel)
        assertFalse(first.stableEventKey.isNullOrEmpty())
        lines = result + listOf("收款方", "测试收款方")
        repeat(2) {
            realtime.refresh(1)
            advanceTimeBy(241)
        }
        assertEquals("测试收款方", saved.last().structured?.merchantName)
        lines = result + "交易号：TEST01"
        realtime.refresh(1)
        advanceTimeBy(241)
        assertEquals(3, saved.size)
        assertTrue(saved.all { it.stableEventKey == first.stableEventKey })
        lines = listOf("首页")
        realtime.refresh(1)
        advanceTimeBy(241)
        lines = result
        realtime.refresh(1)
        advanceTimeBy(241)
        assertNotEquals(first.stableEventKey, saved.last().stableEventKey)
    }

    @Test
    fun windowDisableSensitiveAndExplicitPauseCancelPendingWork() = listen {
        realtime.refresh(1)
        advanceTimeBy(200)
        realtime.refresh(2)
        advanceTimeBy(100)
        assertTrue(saved.isEmpty())
        realtime.refresh(2, listOf("验证码"))
        advanceTimeBy(241)
        realtime.refresh(2)
        live = false
        advanceTimeBy(241)
        live = true
        realtime.refresh(2)
        realtime.clear()
        advanceTimeBy(241)
        lines = result + "支付密码"
        realtime.refresh(2)
        advanceTimeBy(241)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun parsedFrameCannotReturnToMainAfterPause() = listen {
        val io = TestCoroutineScheduler()
        val delayed = AlipayRealtime({ true }, ::frame, { record(it) }, StandardTestDispatcher(io))
        delayed.refresh(1)
        advanceTimeBy(241)
        io.runCurrent()
        delayed.clear()
        advanceTimeBy(1)
        io.runCurrent()
        assertTrue(saved.isEmpty())
    }

    @Test
    fun serviceRoutesOnePackageAndClearsTheOther() = listen {
        val config = AutoCaptureConfig(
            masterEnabled = true,
            accessibilityEnabled = true,
            wechatAccessibilityEnabled = true,
            alipayAccessibilityEnabled = true
        )
        var wechat = false
        fun route(pkg: String?, settings: AutoCaptureConfig = config) {
            settings.routeRealtime(pkg, false, { wechat = it }) {
                if (it) realtime.refresh(1) else realtime.clear()
            }
        }
        route(WECHAT_PACKAGE)
        assertTrue(wechat)
        route(ALIPAY_PACKAGE)
        assertFalse(wechat)
        route(WECHAT_PACKAGE)
        advanceTimeBy(241)
        route("other")
        assertFalse(wechat)
        route(ALIPAY_PACKAGE, config.copy(alipayAccessibilityEnabled = false))
        advanceTimeBy(241)
        route(ALIPAY_PACKAGE)
        route(null)
        advanceTimeBy(241)
        assertTrue(saved.isEmpty())
        route(ALIPAY_PACKAGE)
        advanceTimeBy(241)
        assertEquals(1, saved.size)
    }
}
