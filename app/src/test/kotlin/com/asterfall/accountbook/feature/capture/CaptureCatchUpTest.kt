package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureCatchUpTest {
    private val cursor = CaptureCatchUpCursor(
        "test",
        lastSmsId = 0,
        since = mapOf(CaptureChannel.BANK_SMS to 1L, CaptureChannel.ALIPAY_NOTIFICATION to 1L)
    )
    private val saved = AutoCaptureOutcome.Saved("a", 1, TransactionType.EXPENSE, 1, "", false, "b")
    private val failure = AutoCaptureOutcome.Failed(AppError.WRITE_FAILED)

    private fun row(id: Long, sent: Long = 0) = InboxRow(id, "95555", "测试", 100, sent)

    @Test
    fun onlyEmptyCursorAnchorsAtZeroAndRebuildDoesNotScan() {
        assertNull(latestInboxId(null) { error("没有游标") })
        assertNull(latestInboxId(1) { null })
        assertEquals(0L, latestInboxId(0) { error("空表") })
        assertEquals(42L, latestInboxId(1) { 42 })
        assertEquals(InboxAction.STOP, inboxAction(-1, null))
        assertEquals(InboxAction.ANCHOR, inboxAction(-1, 42))
        assertEquals(InboxAction.ANCHOR, inboxAction(42, 0))
        assertEquals(InboxAction.SCAN, inboxAction(42, 43))
    }

    @Test
    fun expandedWalletNoticesKeepSeparateMovementsAndDiscardMirrors() {
        val first = "支付成功 ¥12.00 商户名称：合成店"
        val second = "支付成功 ¥7.50 商户名称：合成乙"
        val lines = arrayOf<CharSequence>(first, second, second, " ")
        assertEquals(listOf(first, second), walletLines(lines, 100, 100).map { it.body })
        assertTrue(walletLines(lines, 100, 101).isEmpty())
        assertTrue(walletLines(arrayOf(first, "交易失败"), 100, 1).isEmpty())
        assertTrue(walletLines(arrayOf("支付成功", "￥12.00"), 100, 1).isEmpty())
    }

    @Test
    fun activeNotificationReusesItsTimeButANewPostingGetsANewSeenKey() {
        fun extract(at: Long): RawCaptureSignal {
            val message = requireNotNull(postedMessage(at, listOf("支付成功7.50元"), null))
            val signal = RawCaptureSignal(
                CaptureChannel.ALIPAY_NOTIFICATION,
                "pkg",
                "支付宝",
                message.body,
                message.time,
                catchUp = cursor
            )
            return CaptureCatchUpPolicy.identifyNotification(signal, "same-id", false)
        }
        val first = extract(1000)
        assertEquals(first.stableEventKey, extract(1000).stableEventKey)
        assertNotEquals(first.stableEventKey, extract(121000).stableEventKey)
        assertEquals(first.notificationRepostKey, extract(6000).notificationRepostKey)
    }

    @Test
    fun mixedSendersNeverBorrowLatestBankTitleEvenAfterFiltering() {
        val contact = PostedMessage("【招商银行】支出CNY 7.50", 1, "普通联系人")
        val unknown = PostedMessage("支出CNY 7.50", 2)
        val bank = PostedMessage("支出CNY 7.50", 3, "95555")
        val messages = listOf(contact, unknown, bank).individualSenders()
        assertEquals(listOf("普通联系人", "", "95555"), messages.map { it.sender ?: "95555" })
        assertNull(listOf(unknown).individualSenders().single().sender)
        assertEquals("", listOf(bank, unknown).individualSenders().last().sender)
    }

    @Test
    fun ledgerUnavailableStopsBothScansBeforeFailedRow() = runBlocking {
        val unavailable = AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)
        var index = 0L
        var last = 0L
        val result = scanInbox(cursor, { row(++index) }, {
            if (index ==
                1L
            ) {
                saved
            } else {
                unavailable
            }
        }) {
            last = it
            true
        }
        assertFalse(result)
        assertEquals(1L, last)
        assertEquals(2L, index)
        var calls = 0
        val signals = List(3) { row(it.toLong()).signal(cursor) }
        assertFalse(scanNotifications(signals) { if (++calls == 2) unavailable else saved })
        assertEquals(2, calls)
    }

    @Test
    fun exactPreflightIncludesLaterRowsOutsideBatchAndDoesNotConsumeThem() = runBlocking {
        val first = InboxRow(200, "95555", "测试", 100000, 0)
        val second = InboxRow(201, "95555", "测试", 105000, 105000)
        val key = requireNotNull(second.signal(cursor).stableEventKey)
        val full = List(199) { row(it + 1L, 1) } + first
        for (batch in listOf(listOf(first, second), full)) {
            var settled = emptySet<String>()
            val ready = batch.preSettleExactClaims({ window ->
                assertEquals(40000L..160000L, window)
                setOf(key)
            }) {
                settled = it
                true
            }
            assertTrue(ready)
            assertEquals(setOf(key), settled)
        }
        assertFalse(full.preSettleExactClaims({ null }) { error("查询失败") })
        assertFalse(full.preSettleExactClaims({ setOf(key) }) { false })
        assertTrue(listOf(second).preSettleExactClaims({ error("无兜底行") }) { false })
    }

    @Test
    fun inboxUsesCarrierTimeUnlessMissing() {
        val fallback = row(1).signal(cursor)
        assertEquals(100L, fallback.timestampMillis)
        assertTrue(fallback.fallbackSmsDate)
        assertTrue(row(2, -1).signal(cursor).fallbackSmsDate)
        val sent = row(3, 90).signal(cursor)
        assertEquals(90L, sent.timestampMillis)
        assertFalse(sent.fallbackSmsDate)
    }

    @Test
    fun failureRetainsPreviousProgressWithoutConsumingFailedRow() = runBlocking {
        var last = 0L
        var index = 0L
        val results =
            listOf(AutoCaptureOutcome.Ignored, AutoCaptureOutcome.DuplicateSkipped, failure)
        val success = scanInbox(cursor, { row(++index) }, { results[(index - 1).toInt()] }) {
            last = it
            true
        }
        assertFalse(success)
        assertEquals(2L, last)
        assertEquals(3L, index)
    }

    @Test
    fun smsRowAndSavedLimitsAreIndependentOfNotificationBudget() = runBlocking {
        var index = 0L
        assertTrue(
            scanInbox(cursor, {
                row(++index)
            }, { AutoCaptureOutcome.Ignored }) { it == 200L }
        )
        assertEquals(200L, index)
        index = 0
        assertTrue(scanInbox(cursor, { row(++index) }, { saved }) { it == 20L })
        assertEquals(20L, index)
        val signals = List(30) { row(it.toLong()).signal(cursor) }
        var count = 0
        assertTrue(
            scanNotifications(signals) {
                count++
                saved
            }
        )
        assertEquals(20, count)
        assertFalse(scanNotifications(signals) { failure })
    }

    @Test
    fun notificationMessagesExpireIndependentlyOfPostTime() {
        val first = row(1, 100).signal(cursor)
        val second = row(2, 101).signal(cursor)
        assertEquals(listOf(second), listOf(first, second).recentMessages(86_400_101))
        assertTrue(messagesSince(listOf(PostedMessage(" ", 100)), 1) { error("摘要") }.isEmpty())
    }

    @Test
    fun queryFailureDoesNotThrottleRetryAndGenerationChangeResetsSuccess() = runBlocking {
        val coordinator = CatchUpCoordinator { 1L }
        var queries = 0
        var version = cursor
        suspend fun trigger() = coordinator.run(true, false, { version }, { true }, {
            queries++
            if (queries == 1) throw SecurityException()
            true
        })
        trigger()
        trigger()
        trigger()
        assertEquals(2, queries)
        version = cursor.copy(generation = 1)
        trigger()
        assertEquals(3, queries)
    }

    @Test
    fun destroyingOldInstanceCannotDisconnectReplacement() {
        val state = ListenerConnection<Any>()
        val first = Any()
        val second = Any()
        state.connect(first)
        state.connect(second)
        assertFalse(state.disconnect(first))
        assertTrue(state.connected.value)
        assertSame(second, state.current)
        assertTrue(state.disconnect(second))
        assertFalse(state.connected.value)
    }

    @Test
    fun accessibilityOnlyNeverStartsEitherCatchUp() = runBlocking {
        val page = cursor.copy(
            since = mapOf(
                CaptureChannel.WECHAT_ACCESSIBILITY_PAGE to 1L,
                CaptureChannel.WECHAT_BILL_SYNC to 1L,
                CaptureChannel.ALIPAY_BILL_SYNC to 1L,
                CaptureChannel.ALIPAY_ACCESSIBILITY_V2 to 1L
            )
        )
        var reads = 0
        val coordinator = CatchUpCoordinator { 0L }
        coordinator.run(true, false, { page }, { ++reads > 0 }, { ++reads > 0 })
        assertEquals(0, reads)
    }

    @Test
    fun backgroundDisabledOrUnavailableLedgerCannotStartEitherSource() = runBlocking {
        val coordinator = CatchUpCoordinator { 0L }
        coordinator.run(false, false, { error("读取账本") }, { error("通知") }, { error("短信") })
        var calls = 0
        coordinator.run(true, false, { null }, {
            calls++
            true
        }, {
            calls++
            true
        })
        assertEquals(0, calls)
    }

    @Test
    fun singleFlightThrottlesOnlySuccessfulSourcesAndRetriesDisconnectedListener() = runBlocking {
        var time = 0L
        val coordinator = CatchUpCoordinator { time }
        var notifications = 0
        var sms = 0
        suspend fun trigger() = coordinator.run(true, false, { cursor }, {
            yield()
            ++notifications > 1
        }, {
            sms++
            true
        })
        List(4) { async { trigger() } }.awaitAll()
        assertEquals(2, notifications)
        assertEquals(1, sms)
        time = 2000
        trigger()
        assertEquals(3, notifications)
        assertEquals(2, sms)
    }
}
