package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.LocalDate
import java.time.YearMonth

@Suppress("MagicNumber")
enum class Baseline(val months: Int) { PREVIOUS(1), THREE(3), SIX(6) }

data class ExpenseSpan(val month: YearMonth, val days: Int) {
    val start: LocalDate get() = month.atDay(1)
    val endExclusive: LocalDate get() = start.plusDays(days.toLong())
    operator fun contains(date: LocalDate) = date >= start && date < endExclusive
}

// 统一按本期、上月、上上月……排列。历史月按完整自然月比较。
data class ChangeWindow(val month: YearMonth, val mode: Baseline, val today: LocalDate?) {
    val ongoing = today != null
    private val months = (0..mode.months).map { month.minusMonths(it.toLong()) }
    private val cutoff = today?.let { minOf(it.dayOfMonth, months.minOf(YearMonth::lengthOfMonth)) }
    val spans = months.map { ExpenseSpan(it, cutoff ?: it.lengthOfMonth()) }
    val current = spans.first()
    val previous = spans.drop(1)
    val omitted = today?.dayOfMonth?.takeIf { it > current.days }?.let { current.days + 1..it }

    companion object {
        fun at(month: YearMonth, mode: Baseline, date: LocalDate): ChangeWindow {
            require(month in YearMonth.from(LedgerCalendar.FIRST_DATE)..YearMonth.from(date))
            return ChangeWindow(month, mode, date.takeIf { YearMonth.from(it) == month })
        }
    }
}
