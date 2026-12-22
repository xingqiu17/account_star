package com.asterfall.accountbook.feature.chart

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.usecase.ledger.ObserveChartsUseCase
import com.asterfall.accountbook.feature.ExpenseSession
import com.asterfall.accountbook.feature.ExpenseStats
import java.time.LocalDate
import java.time.YearMonth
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
class ChartViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val stats = ExpenseStats()
    private val model = ChartViewModel(ObserveChartsUseCase(stats))
    private val today = LocalDate.of(2024, 3, 1)
    private val month = YearMonth.from(today)
    private val state get() = requireNotNull(model.state.value)
    private val category = Category(2, TransactionType.EXPENSE, "餐饮", "meal", true, false)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        stats.shares.value = listOf(CategoryShare(category, 100, 1))
        stats.days.value = listOf(DailyExpense(today, 100, 1))
        model.show(ExpenseSession, month, today)
        dispatcher.scheduler.runCurrent()
    }

    @After
    fun finish() {
        Dispatchers.resetMain()
    }

    @Test
    fun midnightExtendsTrendWithoutMovingSelectionAndMonthUsesSharedRange() {
        assertSame(stats.ranges.first(), stats.ranges.last())
        assertEquals(1, state.trend.days.size)
        assertEquals(0, dayIndex(45f, 100, 1))
        model.move(-1)
        assertEquals(today, state.date)
        model.show(ExpenseSession, month, today.plusDays(1))
        dispatcher.scheduler.runCurrent()
        assertEquals(2, state.trend.days.size)
        model.move(1)
        model.move(1)
        assertEquals(today.plusDays(1), state.date)
        model.move(-1)
        assertEquals(today, state.date)
        model.show(ExpenseSession, month.minusMonths(1), today)
        dispatcher.scheduler.runCurrent()
        assertEquals(month.minusMonths(1), state.month)
        assertEquals(29, state.trend.days.size)
        assertEquals(28, dayIndex(200f, 100, 29))
        assertEquals(0, dayIndex(-10f, 100, 29))
    }

    @Test
    fun legendUsesTwoColumnsOnlyWhenWidthAndFontAllow() {
        assertEquals(2, RingLegend.columns(280f, 1.25f))
        assertEquals(1, RingLegend.columns(279.9f, 1f))
        assertEquals(1, RingLegend.columns(400f, 1.26f))
    }

    @Test
    fun lastLegendRowContainsOnlyOtherAndTappingAgainClearsSelection() {
        stats.shares.value = (1L..8L).map { CategoryShare(category.copy(id = it), 10L, 1) }
        dispatcher.scheduler.runCurrent()
        val rows = state.ring.sectors.chunked(RingLegend.columns(320f, 1f))
        assertEquals(listOf(2, 2, 2, 1), rows.map { it.size })
        val other = rows.last().single()
        assertNull(other.category)
        model.sector(other)
        assertEquals(other, state.sector)
        model.sector(other)
        assertNull(state.sector)
    }

    @Test
    fun validSectorSurvivesRenameThenDisappearsAfterEdit() {
        model.sector(state.ring.sectors.single())
        stats.shares.value = listOf(CategoryShare(category.copy(name = "新名"), 200, 1))
        dispatcher.scheduler.runCurrent()
        assertEquals("新名", state.sector?.category?.name)
        assertEquals(200L, state.sector?.amountFen)
        stats.shares.value = emptyList()
        stats.days.value = emptyList()
        dispatcher.scheduler.runCurrent()
        assertNull(state.sector)
        assertNull(state.date)
    }
}
