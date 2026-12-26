package com.asterfall.accountbook.feature.search

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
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
import kotlinx.coroutines.flow.flow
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
    private val categories = FakeCategories()
    private val model = SearchViewModel(
        SearchExpensesUseCase(transactions, stats, calendar),
        categories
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
    fun failedAggregatesRetryIndependentlyWithoutReplacingFeed() {
        var summaries = 0
        var days = 0
        val failing = object : StatisticsRepository by stats {
            override fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter) = flow {
                check(++summaries > 1)
                emit(ExpenseSummary(1, 200))
            }

            override fun observeSearchDailyTotals(handle: LedgerHandle, filter: ExpenseFilter) =
                flow {
                    check(++days > 1)
                    emit(mapOf(today to 200L))
                }
        }
        val search = SearchExpensesUseCase(transactions, failing, calendar)
        val subject = SearchViewModel(search, categories)
        subject.attach(ExpenseSession, initial)
        scheduler.runCurrent()
        val feed = requireNotNull(subject.feed.value)
        assertSame(Load.Failed, feed.summary.value)
        assertSame(Load.Failed, feed.daily.value)
        feed.retrySummary()
        scheduler.runCurrent()
        assertSame(feed, subject.feed.value)
        assertEquals(Load.Data(ExpenseSummary(1, 200)), feed.summary.value)
        assertSame(Load.Failed, feed.daily.value)
        assertEquals(1, days)
        feed.retryDaily()
        scheduler.runCurrent()
        assertSame(feed, subject.feed.value)
        assertEquals(Load.Data(mapOf(today to 200L)), feed.daily.value)
        assertEquals(2, summaries)
    }

    @Test
    fun onlyReferencedHiddenExpensesAppearInOptions() {
        val normal = Category(1, TransactionType.EXPENSE, "餐饮", "meal", true, false)
        val hidden = Category(40, TransactionType.EXPENSE, "未定义", "undefined", true, false)
        val income = hidden.copy(id = 41, type = TransactionType.INCOME)
        for (count in 0L..1L) {
            categories.rows = listOf(
                CategoryItem(normal, 0),
                CategoryItem(hidden, count),
                CategoryItem(income, 1)
            )
            model.loadOptions()
            scheduler.runCurrent()
            val expected = if (count == 0L) listOf(normal) else listOf(normal, hidden)
            assertEquals(Load.Data(expected), model.options.value)
        }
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
