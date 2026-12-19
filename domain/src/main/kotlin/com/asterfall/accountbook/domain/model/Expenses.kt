package com.asterfall.accountbook.domain.model

import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.LocalDate
import java.time.YearMonth

private const val INDIVIDUAL_SECTORS = 6

data class ExpenseFilter(
    val keyword: String = "",
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val categoryIds: Set<Long> = emptySet()
) {
    fun validDates(today: LocalDate): Boolean {
        val first = startDate ?: LedgerCalendar.FIRST_DATE
        val last = endDate ?: today
        return first >= LedgerCalendar.FIRST_DATE && first <= last && last <= today
    }
}

data class ExpenseSummary(val count: Long, val totalFen: Long)
data class CategoryShare(val category: Category, val amountFen: Long, val count: Long)
data class DailyExpense(val date: LocalDate, val amountFen: Long, val count: Long)

// category 为空只表示展示用的合并扇区，不能用于检索。
data class Sector(val category: Category?, val amountFen: Long)

class ExpenseRing(shares: List<CategoryShare>) {
    val ranking = shares.filter { it.amountFen > 0 }.sortedWith(
        compareByDescending<CategoryShare> { it.amountFen }.thenBy { it.category.id }
    )
    val totalFen = ranking.sumOf { it.amountFen }
    val count = ranking.sumOf { it.count }
    val sectors = buildList {
        ranking.take(INDIVIDUAL_SECTORS).forEach { add(Sector(it.category, it.amountFen)) }
        val others = ranking.drop(INDIVIDUAL_SECTORS).sumOf { it.amountFen }
        if (others > 0) add(Sector(null, others))
    }
}

class ExpenseTrend(month: YearMonth, today: LocalDate, rows: List<DailyExpense>) {
    val days: List<DailyExpense>
    val totalFen: Long
    val averageFen: Long
    val defaultDate: LocalDate?

    init {
        val indexed = rows.associateBy { it.date }
        val last = minOf(today, month.atEndOfMonth())
        val length = if (last < month.atDay(1)) 0 else last.dayOfMonth
        days = (1..length).map {
            val date = month.atDay(it)
            indexed[date] ?: DailyExpense(date, 0, 0)
        }
        totalFen = days.sumOf { it.amountFen }
        averageFen = if (length == 0) 0 else (totalFen + length / 2) / length
        defaultDate = days.lastOrNull { it.amountFen > 0 }?.date
    }
}
