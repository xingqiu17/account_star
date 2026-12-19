package com.asterfall.accountbook.domain.model

import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpensesTest {
    private val today = LocalDate.of(2024, 3, 10)

    @Test
    fun rawKeywordIsValidatedBeforeNormalization() {
        for (input in listOf("", " 　\u00a0")) {
            assertEquals(AppResult.Success(""), NameRules.searchKeyword(input))
        }
        assertEquals(AppResult.Success("a%_"), NameRules.searchKeyword(" A%_　"))
        val full = "🍜".repeat(100)
        assertEquals(AppResult.Success(full), NameRules.searchKeyword(full))
        assertEquals(AppResult.Failure(AppError.NAME_TOO_LONG), NameRules.searchKeyword(" $full"))
        for (invalid in listOf("\t", "\u2028", "\u2029", "\u0000")) {
            assertEquals(
                AppResult.Failure(AppError.INVALID_NAME_CHARACTER),
                NameRules.searchKeyword(invalid)
            )
        }
    }

    @Test
    fun inclusiveAndOneSidedRangesStayWithinCalendar() {
        val first = LedgerCalendar.FIRST_DATE
        assertTrue(ExpenseFilter().validDates(today))
        assertTrue(ExpenseFilter(startDate = today).validDates(today))
        assertTrue(ExpenseFilter(endDate = first).validDates(today))
        assertFalse(ExpenseFilter(startDate = first.minusDays(1)).validDates(today))
        assertFalse(ExpenseFilter(endDate = today.plusDays(1)).validDates(today))
        assertFalse(ExpenseFilter(startDate = today, endDate = first).validDates(today))
    }

    @Test
    fun ringKeepsRankingAndMergesOnlyTheTail() {
        val rows = (8L downTo 1L).map {
            val category = Category(it, TransactionType.EXPENSE, "$it", "meal", true, false)
            CategoryShare(category, if (it == 8L) 200 else 100, 1)
        }
        val ring = ExpenseRing(rows)
        assertEquals(listOf(8L, 1L, 2L, 3L, 4L, 5L, null), ring.sectors.map { it.category?.id })
        assertEquals(8, ring.ranking.size)
        assertEquals(200L, ring.sectors.last().amountFen)
        assertEquals(900L, ring.sectors.sumOf { it.amountFen })
        assertTrue(ExpenseRing(emptyList()).sectors.isEmpty())
    }

    @Test
    fun trendFillsLeapMonthAndStopsAtToday() {
        val month = YearMonth.from(today)
        val leap = ExpenseTrend(month.minusMonths(1), today, emptyList())
        assertEquals(29, leap.days.size)
        assertNull(leap.defaultDate)
        val rows =
            listOf(
                DailyExpense(today.minusDays(1), 125, 1),
                DailyExpense(today.plusDays(1), 100, 1)
            )
        val trend = ExpenseTrend(month, today, rows)
        assertEquals(10, trend.days.size)
        assertEquals(0L, trend.days.last().amountFen)
        assertEquals(125L, trend.totalFen)
        assertEquals(13L, trend.averageFen)
        assertEquals(today.minusDays(1), trend.defaultDate)
        assertEquals(1, ExpenseTrend(month, month.atDay(1), rows).days.size)
    }
}
