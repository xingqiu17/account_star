package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncProvider.ALIPAY
import com.asterfall.accountbook.domain.model.BillSyncProvider.WECHAT
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BillSyncRepository
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeLedger : BillSyncRepository {
    val starts = mutableListOf<Long?>()
    val states = mutableMapOf<BillSyncProvider, BillSyncState>()
    var epoch = "original"
    var fail = false
    var save = false
    var copies = 0
    var writes = 0
    var afterWrite: () -> Unit = {}

    override suspend fun loadBillSyncState(provider: BillSyncProvider) = states[provider]

    override suspend fun beginBillSync(
        provider: BillSyncProvider,
        historyStartAt: Long?,
        deepSync: Boolean
    ): BillSyncSessionContext {
        starts += historyStartAt
        val start = historyStartAt ?: states[provider]?.historyStartAt ?: 0L
        return BillSyncSessionContext(provider.name, provider, epoch, 1, start, deepSync)
    }

    override suspend fun ingestBillSync(
        signal: RawCaptureSignal,
        session: BillSyncSessionContext
    ): AutoCaptureOutcome {
        if (fail || !save) {
            return if (fail) AutoCaptureOutcome.Ignored else AutoCaptureOutcome.DuplicateSkipped
        }
        writes++
        afterWrite()
        return AutoCaptureOutcome.Saved(
            "id",
            1,
            TransactionType.EXPENSE,
            100,
            "合成店",
            false,
            "token"
        )
    }

    override suspend fun finishBillSync(expectedEpoch: String) {
        check(expectedEpoch == epoch)
        copies++
    }

    override suspend fun commitBillSyncState(
        state: BillSyncState,
        session: BillSyncSessionContext
    ): Boolean {
        states[state.provider] = state
        return true
    }
}

private class FakeScreen : BillScreen {
    val opened = mutableListOf<BillSyncSessionContext>()
    var home = false
    var unsafe = false
    var wait = false
    var loading = false
    var header = listOf("账单", "全部交易", "3月", "支出￥2.00")
    var rows = listOf("合成店,今天 10:00,支出2元")
    var nativeAlipayRows: List<String>? = null
    var footer = listOf("没有更多了")
    val directions = mutableListOf<Boolean>()
    var onScroll: (Boolean) -> Unit = {}
    var reads = 0
    val batch = BillBatch { block ->
        block()
        home = true
    }

    override suspend fun open(session: BillSyncSessionContext) {
        opened += session
        if (wait) awaitCancellation()
    }

    override fun read(): BillFrame {
        val frame = BillFrame(1)
        reads++
        val visible = if (opened.last().provider == ALIPAY) {
            nativeAlipayRows ?: rows.map { it.replace(",今天 10:00,支出", ",-") + ",今天 10:00" }
        } else {
            rows
        }
        val lines = header + visible + footer
        lines.forEachIndexed { index, line -> frame.add(ScreenLabel(1, index, line), true) }
        if (loading) frame.add(ScreenLabel(1, 9, "加载中"), false)
        return frame
    }

    override suspend fun scroll(frame: BillFrame, towardTop: Boolean) {
        directions += towardTop
        onScroll(towardTop)
    }

    override fun verify() = check(!unsafe)
}

@OptIn(ExperimentalCoroutinesApi::class)
class BillSyncCoordinatorTest {
    private val dispatcher = StandardTestDispatcher()
    private val ledger = FakeLedger()
    private val screen = FakeScreen()
    private val notices = mutableListOf<Pair<String, SyncStage>>()
    private val clock = Clock.fixed(Instant.parse("2026-03-15T04:00:00Z"), ZoneOffset.UTC)
    private lateinit var sync: BillSyncCoordinator

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        sync = BillSyncCoordinator(
            ledger,
            LedgerCalendar(clock),
            { ledger.epoch },
            { screen.batch },
            { id, progress -> notices += id to progress.stage },
            dispatcher
        )
    }

    @After
    fun close() = Dispatchers.resetMain()

    @Test
    fun oneExplicitMonthChoiceRunsBothInOrderOnceAndPreservesState() = runTest {
        sync.start(null, true)
        sync.start(ALIPAY, false)
        runCurrent()
        assertEquals(SyncStage.CHOOSE, sync.progress.value.stage)
        assertTrue(ledger.starts.isEmpty())
        sync.choose(true)
        advanceUntilIdle()
        val month = Instant.parse("2026-02-28T16:00:00Z").toEpochMilli()
        assertEquals(listOf(month, month), ledger.starts)
        assertEquals(listOf(WECHAT, ALIPAY), screen.opened.map { it.provider })
        assertTrue(screen.opened.all { it.deepSync })
        assertTrue(screen.home)
        assertEquals(setOf(WECHAT, ALIPAY), ledger.states.keys)
        assertEquals(listOf(SyncStage.RUNNING, SyncStage.COMPLETE), notices.map { it.second })
        assertEquals(1, notices.map { it.first }.distinct().size)
        sync.start(WECHAT, false)
        advanceUntilIdle()
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
        assertFalse(screen.opened.last().deepSync)
        assertEquals(month, screen.opened.last().historyStartAt)
    }

    @Test
    fun decoratedBillControlsStillAllowUnfilteredSync() = runTest {
        ledger.save = true
        screen.header = listOf("賬單，按鈕", "全部交易,按钮。点按两次即可激活", "3月", "支出￥2.00")
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
        assertEquals(1, sync.progress.value.saved)
    }

    @Test
    fun miniProgramMerchantStillCompletesWechatAndContinuesToAlipay() = runTest {
        ledger.save = true
        screen.rows = listOf("合成店小程序,今天 10:00,支出1元")
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(listOf(WECHAT, ALIPAY), screen.opened.map { it.provider })
        assertEquals(setOf(WECHAT, ALIPAY), ledger.states.keys)
        assertEquals(2, sync.progress.value.saved)
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
    }

    @Test
    fun defaultIsNullAndMonthOnlyAppliesToMissingProvider() = runTest {
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(1, sync.progress.value.duplicates)
        assertEquals(0, ledger.copies)
        sync.start(null, false)
        runCurrent()
        sync.choose(true)
        advanceUntilIdle()
        val month = Instant.parse("2026-02-28T16:00:00Z").toEpochMilli()
        assertEquals(listOf(null, null, month), ledger.starts)
    }

    @Test
    fun changedLedgerDuringChoiceNeverOpensPaymentApp() = runTest {
        sync.start(null, false)
        runCurrent()
        ledger.epoch = "replaced"
        sync.choose(true)
        advanceUntilIdle()
        assertTrue(screen.opened.isEmpty())
        assertEquals(SyncStage.PARTIAL, sync.progress.value.stage)
    }

    @Test
    fun guardAbortPreventsCommitNextAppAndForegroundReturn() = runTest {
        screen.unsafe = true
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
    }

    @Test
    fun failedWriteDoesNotAdvanceBaseline() = runTest {
        ledger.fail = true
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
        assertEquals(1, sync.progress.value.failed)
    }

    @Test
    fun staleStopCannotCancelActiveRunButMatchingStopEndsBatch() = runTest {
        screen.wait = true
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        runCurrent()
        sync.stop("old-id")
        assertEquals(SyncStage.RUNNING, sync.progress.value.stage)
        sync.stop(notices.single().first)
        advanceUntilIdle()
        assertAborted(SyncStage.STOPPED)
    }

    @Test
    fun timeoutEndsWholeBatch() = runTest {
        screen.wait = true
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.TIMEOUT)
    }

    @Test
    fun loadingTimeoutIsNotAnEmptySuccessfulBill() = runTest {
        screen.loading = true
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
    }

    @Test
    fun switchingOutBetweenRowsBlocksNextWriteAndFlushesOnce() = runTest {
        ledger.save = true
        screen.rows = List(3) { "合成$it,今天 10:00,支出1元" }
        ledger.afterWrite = { screen.unsafe = true }
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
        assertEquals(1, ledger.writes)
        assertEquals(1, ledger.copies)
    }

    @Test
    fun stopDuringCommittedWriteStillCopiesExactlyOnce() = runTest {
        ledger.save = true
        ledger.afterWrite = { sync.stop() }
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.STOPPED)
        assertEquals(1, sync.progress.value.saved)
        assertEquals(1, ledger.copies)
    }

    @Test
    fun bothProvidersShareOneCopyForMultipleWrites() = runTest {
        ledger.save = true
        screen.rows = List(3) { "合成$it,今天 10:00,支出1元" }
        sync.start(null, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
        assertEquals(6, sync.progress.value.saved)
        assertEquals(1, ledger.copies)
    }

    @Test
    fun filteredOrUnprovenHeaderNeverAdvancesState() = runTest {
        for (header in listOf(listOf("账单", "全部交易"), screen.header + "已筛选(1)")) {
            screen.header = header
            screen.opened.clear()
            sync.start(WECHAT, false)
            runCurrent()
            sync.choose(false)
            advanceUntilIdle()
            assertAborted(SyncStage.PARTIAL)
        }
        assertEquals(0, ledger.copies)
    }

    @Test
    fun nativeAlipayRowCategoriesDoNotIndicateActiveFilters() = runTest {
        screen.header = listOf("账单", "全部", "筛选", "3月")
        screen.nativeAlipayRows = listOf(
            "合成甲", "-1.00", "转账", "今天 10:03",
            "合成乙", "+2.00", "退款", "今天 10:02",
            "合成丙", "-3.00", "红包", "今天 10:01"
        )
        ledger.save = true
        sync.start(ALIPAY, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
        assertEquals(3, ledger.writes)
        assertEquals(3, ledger.states[ALIPAY]?.headMarkers?.size)
    }

    @Test
    fun explicitFilterStatesNeverCommitBaseline() = runTest {
        val filters = listOf(
            "筛选 (1)", "篩選 （ 2 ）", "筛选 3", "已筛选", "清空筛选", "重置筛选", "取消筛选", "仅看转账", "仅看支出"
        )
        for (filter in filters) {
            screen.header = listOf("账单", "全部交易", "3月", filter)
            screen.opened.clear()
            sync.start(WECHAT, false)
            runCurrent()
            sync.choose(false)
            advanceUntilIdle()
            assertAborted(SyncStage.PARTIAL)
        }
    }

    @Test
    fun loadingEllipsesNeverTurnStationaryRowsIntoBottom() = runTest {
        for (label in listOf("正在加载…", "正在加载...", " 正在加載… ", "加载更多", "正在獲取...")) {
            screen.footer = emptyList()
            screen.opened.clear()
            screen.directions.clear()
            val before = screen.reads
            screen.onScroll = { if (!it) screen.footer = listOf(label) }
            sync.start(WECHAT, false)
            runCurrent()
            sync.choose(false)
            advanceUntilIdle()
            assertAborted(SyncStage.PARTIAL)
            assertEquals(listOf(true, false), screen.directions)
            assertTrue(screen.reads - before > 4)
        }
    }

    @Test
    fun reusedListSeeksRealHeadAndDiscardsOldPosition() = runTest {
        val prefix = "合成新,今天 11:00,支出1元"
        screen.onScroll = {
            if (screen.directions.size == 1) screen.rows = listOf(prefix) + screen.rows
        }
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(listOf(true, true), screen.directions)
        assertEquals(2, ledger.states.getValue(WECHAT).headMarkers.size)
    }

    @Test
    fun topSeekIsBoundedAndNeverCommitsMovingHead() = runTest {
        screen.onScroll = { screen.rows = listOf("合成${screen.reads},今天 10:00,支出1元") }
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
        assertEquals(List(4) { true }, screen.directions)
    }

    @Test
    fun stationaryRowsWithLoadingAfterScrollRemainIncomplete() = runTest {
        screen.footer = emptyList()
        screen.onScroll = { towardTop -> screen.loading = !towardTop }
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertAborted(SyncStage.PARTIAL)
        assertEquals(listOf(true, false), screen.directions)
        assertEquals(0, sync.progress.value.saved)
    }

    @Test
    fun twoQuietFramesAfterScrollFinishShortListWithoutFooter() = runTest {
        screen.footer = emptyList()
        sync.start(WECHAT, false)
        runCurrent()
        sync.choose(false)
        advanceUntilIdle()
        assertEquals(listOf(true, false), screen.directions)
        assertEquals(4, screen.reads)
        assertEquals(SyncStage.COMPLETE, sync.progress.value.stage)
        assertEquals(1, sync.progress.value.duplicates)
    }

    private fun assertAborted(stage: SyncStage) {
        assertEquals(stage, sync.progress.value.stage)
        assertEquals(stage, notices.last().second)
        assertEquals(listOf(WECHAT), screen.opened.map { it.provider })
        assertTrue(ledger.states.isEmpty())
        assertFalse(screen.home)
    }
}
