package com.asterfall.accountbook.feature.search

import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.usecase.ledger.SearchExpensesUseCase
import com.asterfall.accountbook.feature.ExpenseSession
import com.asterfall.accountbook.feature.ExpenseStats
import com.asterfall.accountbook.feature.SearchTransactions
import com.asterfall.accountbook.feature.ledger.Load
import com.asterfall.accountbook.feature.settings.FakeCategories
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val scheduler = dispatcher.scheduler
    private val transactions = SearchTransactions()
    private val stats = ExpenseStats()
    private val calendar = LedgerCalendar(
        Clock.fixed(Instant.parse("2026-12-18T16:00:00Z"), ZoneOffset.UTC)
    )
    private val model = SearchViewModel(
        SearchExpensesUseCase(transactions, stats, calendar),
        FakeCategories()
    )
    private val today = calendar.today()
    private val initial = ExpenseFilter(startDate = today, endDate = today, categoryIds = setOf(3))

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        model.attach(ExpenseSession, initial)
        scheduler.runCurrent()
    }

    @After
    fun finish() {
        Dispatchers.resetMain()
    }

    @Test
    fun keywordsAreDebouncedAndAllStreamsShareOneSnapshot() {
        assertEquals(initial, transactions.filters.single())
        model.keyword("A")
        scheduler.advanceTimeBy(200)
        model.keyword(" AB%_　")
        scheduler.advanceTimeBy(299)
        assertEquals(1, transactions.filters.size)
        scheduler.advanceTimeBy(1)
        scheduler.runCurrent()
        val latest = transactions.filters.last()
        assertEquals(initial.copy(keyword = "ab%_"), latest)
        assertSame(latest, stats.filters.last())
        assertSame(latest, stats.filters[2])
        model.keyword("\n")
        scheduler.runCurrent()
        assertEquals(AppError.INVALID_NAME_CHARACTER, model.error.value)
        assertNull(model.feed.value)
    }

    @Test
    fun datesCategoriesAndResetCancelPendingTypingAndDiscardLateResults() {
        val first = stats.summaries.single()
        model.keyword("A")
        model.dates(null, today)
        scheduler.runCurrent()
        assertEquals(initial.copy(keyword = "a", startDate = null), transactions.filters.last())
        model.keyword("B")
        model.select(setOf(5))
        scheduler.runCurrent()
        assertEquals("b", transactions.filters.last().keyword)
        assertEquals(setOf(5L), transactions.filters.last().categoryIds)
        model.keyword("C")
        model.reset()
        scheduler.advanceTimeBy(500)
        assertEquals(4, transactions.filters.size)
        assertEquals(ExpenseFilter(), transactions.filters.last())
        val result = ExpenseSummary(1, 200)
        stats.summaries.last().tryEmit(result)
        first.tryEmit(ExpenseSummary(99, 999))
        scheduler.runCurrent()
        assertEquals(Load.Data(result), model.feed.value?.summary?.value)
        model.attach(ExpenseSession, initial)
        assertEquals(ExpenseFilter(), model.filter.value)
    }
}
