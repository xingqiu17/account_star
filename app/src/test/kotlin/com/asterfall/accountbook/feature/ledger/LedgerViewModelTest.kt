package com.asterfall.accountbook.feature.ledger

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.LedgerSessionEvent
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.usecase.ledger.DeleteTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.ObserveMonthlyLedgerUseCase
import com.asterfall.accountbook.feature.settings.FakeCategories
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModelTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-31T16:00:00Z"), ZoneOffset.UTC)
    private val events = MutableSharedFlow<LedgerSessionEvent>(replay = 1)
    private val january = YearMonth.of(2027, 1)
    private val december = january.minusMonths(1)
    private val requests = mutableMapOf<YearMonth, MutableSharedFlow<LedgerTotals>>()
    private interface TestStore :
        LedgerAccess,
        TransactionRepository,
        StatisticsRepository,
        LedgerHandle

    private val removed = mutableListOf<Long>()
    private val store = object : TestStore {
        override val invalidation = emptyFlow<AppError>()
        override val events = this@LedgerViewModelTest.events
        override fun searchExpenses(handle: LedgerHandle, filter: ExpenseFilter) =
            error("unexpected")
        override fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter) =
            error("unexpected")
        override fun observeSearchDailyTotals(handle: LedgerHandle, filter: ExpenseFilter) =
            error("unexpected")
        override fun observeCategoryShare(handle: LedgerHandle, range: MonthRange) =
            error("unexpected")
        override fun observeDailyTrend(handle: LedgerHandle, range: MonthRange) =
            error("unexpected")
        override suspend fun open() = AppResult.Success<LedgerHandle>(this)
        override suspend fun close(handle: LedgerHandle) = Unit
        override suspend fun add(handle: LedgerHandle, entry: NewTransaction) = error("unexpected")
        override suspend fun getById(handle: LedgerHandle, id: Long) = error("unexpected")
        override suspend fun delete(handle: LedgerHandle, id: Long): AppResult<Unit> {
            removed.add(id)
            return if (id ==
                1L
            ) {
                AppResult.Success(Unit)
            } else {
                AppResult.Failure(AppError.WRITE_FAILED)
            }
        }
        override suspend fun update(handle: LedgerHandle, command: UpdateTransaction) =
            error("unexpected")
        override fun pages(handle: LedgerHandle, range: MonthRange) =
            emptyFlow<PagingData<Transaction>>()
        override fun names(handle: LedgerHandle, categoryId: Long) = emptyFlow<List<String>>()
        override fun monthly(handle: LedgerHandle, range: MonthRange) =
            MutableSharedFlow<LedgerTotals>(replay = 1).also { requests[range.month] = it }

        override fun daily(handle: LedgerHandle, range: MonthRange) =
            flowOf(emptyMap<LocalDate, LedgerTotals>())
    }

    @Test
    fun deleteOnceRejectsForeignSessionAndReportsFailure() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val model = LedgerViewModel(
                FakeCategories(),
                store,
                ObserveMonthlyLedgerUseCase(store, store),
                LedgerCalendar(clock),
                DeleteTransactionUseCase(store)
            )
            dispatcher.scheduler.runCurrent()
            model.remove(object : LedgerHandle by store {}, 9L)
            repeat(2) { model.remove(store, 1L) }
            dispatcher.scheduler.runCurrent()
            assertEquals(AppResult.Success(Unit), model.deletion.value)
            model.remove(store, 2L)
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf(1L, 2L), removed)
            assertEquals(AppResult.Failure(AppError.WRITE_FAILED), model.deletion.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun withModel(
        source: Clock = clock,
        check: TestCoroutineScheduler.(LedgerViewModel) -> Unit
    ) {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val model = LedgerViewModel(
                FakeCategories(),
                store,
                ObserveMonthlyLedgerUseCase(store, store),
                LedgerCalendar(source),
                DeleteTransactionUseCase(store)
            )
            dispatcher.scheduler.runCurrent()
            dispatcher.scheduler.check(model)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun preloadPreservesSelectionAndSelectReusesOverlapAndTrimsEdges() = withModel { model ->
        val initial = model.feeds.value
        assertEquals(setOf(december, january), initial.keys)
        model.preload(december)
        assertSame(initial[january], model.feed.value)
        val october = YearMonth.of(2026, 10)
        model.preload(october)
        runCurrent()
        val warm = model.feeds.value
        val expected = setOf(october.minusMonths(1), october, october.plusMonths(1))
        assertEquals(expected, warm.keys)
        assertEquals(3, requests.values.sumOf { it.subscriptionCount.value })
        assertEquals(0, requests.getValue(january).subscriptionCount.value)
        assertSame(warm.getValue(october), model.feed.value)
        model.saved(january)
        assertNull(model.notice.value)
        model.retry(october.plusMonths(1))
        assertSame(warm.getValue(october), model.feed.value)
        model.select(october)
        model.saved(january)
        assertEquals(january, model.notice.value)
        assertSame(warm.getValue(october), model.feed.value)
        assertEquals(expected, model.feeds.value.keys)
        model.select(october.plusMonths(1))
        assertSame(warm[october], model.feeds.value[october])
        assertEquals(setOf(december, january), initial.keys)
        model.select(YearMonth.of(2000, 1))
        model.preload(YearMonth.of(1999, 12))
        model.select(january.plusMonths(1))
        assertEquals(setOf(YearMonth.of(2000, 1), YearMonth.of(2000, 2)), model.feeds.value.keys)
    }

    @Test
    fun retryReplacesOnlyRequestedMonthAndOpenCancelsAll() = withModel { model ->
        val initial = model.feeds.value
        val stale = requests.getValue(january)
        model.retry(december)
        assertNotSame(initial[december], model.feeds.value[december])
        assertSame(initial[january], model.feed.value)
        val neighbor = model.feeds.value[december]
        model.retry(january)
        runCurrent()
        assertSame(neighbor, model.feeds.value[december])
        assertNotSame(initial[january], model.feed.value)
        assertSame(model.feeds.value[january], model.feed.value)
        assertEquals(0, stale.subscriptionCount.value)
        stale.tryEmit(LedgerTotals(expenseFen = 100))
        runCurrent()
        assertEquals(Load.Loading, model.feed.value?.monthly?.value)
        val beforeOpen = requests.values.toList()
        model.open()
        assertNull(model.feed.value)
        assertEquals(emptyMap<YearMonth, MonthFeed>(), model.feeds.value)
        runCurrent()
        beforeOpen.forEach { assertEquals(0, it.subscriptionCount.value) }
    }

    private var now = clock.instant().minusMillis(1)
    private val source = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = Clock.fixed(now, zone)
        override fun instant() = now
    }

    @Test
    fun openingAcrossMonthChangeKeepsSelectionEvenBeforeReady() = withModel(source) { model ->
        model.open()
        now = clock.instant()
        model.refreshDate()
        runCurrent()
        assertEquals(january, model.feed.value?.month)
        model.open()
        now = clock.instant().minusMillis(1)
        model.refreshDate()
        runCurrent()
        assertEquals(december, model.feed.value?.month)
        model.open()
        now = Instant.parse("2026-11-01T00:00:00Z")
        runCurrent()
        assertEquals(december.minusMonths(1), model.feed.value?.month)
    }

    @Test
    fun clockAdjustmentReschedulesBeijingMidnight() {
        now = clock.instant().minusSeconds(600)
        withModel(source) { model ->
            val follow = CoroutineScope(Dispatchers.Main).launch { model.followDate() }
            runCurrent()
            now = clock.instant().minusSeconds(60)
            model.refreshDate()
            runCurrent()
            now = clock.instant()
            advanceTimeBy(60_000)
            runCurrent()
            follow.cancel()
            assertEquals(january.atDay(1), model.today.value)
            assertEquals(january, model.feed.value?.month)
        }
    }

    @Test
    fun beijingMidnightFollowsCurrentMonthButPreservesHistoryAndClampsRollback() {
        withModel(source) { model ->
            val selected = model.feed.value
            assertEquals(december, selected?.month)
            assertNull(model.feeds.value[january])
            val follow = CoroutineScope(Dispatchers.Main).launch { model.followDate() }
            runCurrent()
            now = clock.instant()
            advanceTimeBy(1)
            runCurrent()
            follow.cancel()
            assertSame(selected, model.feeds.value[december])
            assertEquals(january, model.feed.value?.month)
            model.select(december)
            now = Instant.parse("2027-02-01T00:00:00Z")
            model.refreshDate()
            assertEquals(december, model.feed.value?.month)
            now = Instant.parse("2026-11-01T00:00:00Z")
            model.refreshDate()
            assertEquals(december.minusMonths(1), model.feed.value?.month)
        }
    }

    @Test
    fun replacementRebuildsFeedAndRejectsLateFaultsFromOldHandle() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val nextCategories = MutableSharedFlow<List<Category>>()
            val categories = object : CategoryRepository by FakeCategories() {
                override fun enabled(handle: LedgerHandle) =
                    if (handle === store) flowOf(emptyList<Category>()) else nextCategories
            }
            val model = LedgerViewModel(
                categories,
                store,
                ObserveMonthlyLedgerUseCase(store, store),
                LedgerCalendar(clock),
                DeleteTransactionUseCase(store)
            )
            val nextErrors = MutableSharedFlow<AppError>(replay = 1)
            val next = object : LedgerHandle {
                override val invalidation = nextErrors
            }
            dispatcher.scheduler.runCurrent()
            assertEquals(emptyList<Category>(), model.enabledCategories.value)
            model.select(december)
            dispatcher.scheduler.runCurrent()
            val old = model.feeds.value[january]
            val subscriptions = requests.values.toList()
            model.saved(YearMonth.of(2026, 9))
            events.tryEmit(LedgerSessionEvent.Replaced(next))
            dispatcher.scheduler.runCurrent()
            assertNull(model.enabledCategories.value)
            assertEquals(1, nextCategories.subscriptionCount.value)
            model.fault(store, AppError.STALE_SESSION)
            events.tryEmit(LedgerSessionEvent.Fault(AppError.LEDGER_UNAVAILABLE))
            dispatcher.scheduler.runCurrent()
            assertEquals(Startup.Ready(next, 1), model.startup.value)
            assertNull(model.notice.value)
            assertNotSame(old, model.feed.value)
            assertEquals(january, model.feed.value?.month)
            assertEquals(setOf(december, january), model.feeds.value.keys)
            subscriptions.forEach { assertEquals(0, it.subscriptionCount.value) }
            nextErrors.tryEmit(AppError.LEDGER_CORRUPT)
            dispatcher.scheduler.runCurrent()
            assertEquals(Startup.Fault(AppError.LEDGER_CORRUPT), model.startup.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun rapidMonthChangesRejectDelayedResultsAndRevokedSession() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            val model =
                LedgerViewModel(
                    FakeCategories(),
                    store,
                    ObserveMonthlyLedgerUseCase(store, store),
                    LedgerCalendar(clock),
                    DeleteTransactionUseCase(store)
                )
            val scheduler = dispatcher.scheduler
            scheduler.runCurrent()
            val stale = requests.getValue(january)
            model.select(january.minusMonths(2))
            scheduler.runCurrent()
            assertEquals(0, stale.subscriptionCount.value)
            model.select(january)
            scheduler.runCurrent()
            val latest = requireNotNull(model.feed.value)
            model.select(january.plusMonths(1))
            requests.getValue(january).tryEmit(LedgerTotals(expenseFen = 300))
            stale.tryEmit(LedgerTotals(expenseFen = 100))
            requests.getValue(december).tryEmit(LedgerTotals(expenseFen = 200))
            scheduler.runCurrent()
            assertSame(latest, model.feed.value)
            assertEquals(Load.Data(LedgerTotals(expenseFen = 300)), latest.monthly.value)
            events.tryEmit(LedgerSessionEvent.Fault(AppError.LEDGER_CORRUPT))
            scheduler.runCurrent()
            assertNull(model.feed.value)
            assertEquals(emptySet<YearMonth>(), model.feeds.value.keys)
            assertEquals(Startup.Fault(AppError.LEDGER_CORRUPT), model.startup.value)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
