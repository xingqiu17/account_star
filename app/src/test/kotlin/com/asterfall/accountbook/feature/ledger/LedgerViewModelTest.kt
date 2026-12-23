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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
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
    private val requests = mutableListOf<MutableSharedFlow<LedgerTotals>>()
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
            MutableSharedFlow<LedgerTotals>(replay = 1).also { requests.add(it) }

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

    @Test
    fun monthSwipeRequiresDistanceAndHorizontalDominance() {
        assertEquals(1, horizontalSwipeDirection(-80f, 20f, 60f))
        assertEquals(-1, horizontalSwipeDirection(60f, -10f, 60f))
        assertEquals(0, horizontalSwipeDirection(59f, 0f, 60f))
        assertEquals(0, horizontalSwipeDirection(-60f, 40f, 60f))
        assertEquals(0, horizontalSwipeDirection(70f, -100f, 60f))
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
            val old = model.feed.value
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
            val january = YearMonth.of(2027, 1)
            assertEquals(january, model.feed.value?.month)
            model.select(january.minusMonths(1))
            scheduler.runCurrent()
            model.select(january)
            scheduler.runCurrent()
            val latest = requireNotNull(model.feed.value)
            model.select(january.plusMonths(1))
            requests.last().tryEmit(LedgerTotals(expenseFen = 300))
            requests.first().tryEmit(LedgerTotals(expenseFen = 100))
            requests[1].tryEmit(LedgerTotals(expenseFen = 200))
            scheduler.runCurrent()
            assertSame(latest, model.feed.value)
            assertEquals(Load.Data(LedgerTotals(expenseFen = 300)), latest.monthly.value)
            events.tryEmit(LedgerSessionEvent.Fault(AppError.LEDGER_CORRUPT))
            scheduler.runCurrent()
            assertNull(model.feed.value)
            assertEquals(Startup.Fault(AppError.LEDGER_CORRUPT), model.startup.value)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
