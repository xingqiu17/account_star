package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.dao.ExpenseFilterQuery
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import kotlinx.coroutines.flow.map

class RoomStatisticsRepository : StatisticsRepository {
    override fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter) =
        handle.session.database.statistics().summary(ExpenseFilterQuery(filter).summary())

    override fun observeSearchDailyTotals(handle: LedgerHandle, filter: ExpenseFilter) =
        handle.session.database.statistics().matchedDays(ExpenseFilterQuery(filter).daily())
            .map { rows -> rows.associate { LocalDate.parse(it.day) to it.total } }

    override fun observeCategoryShare(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .shares(range.start.toString(), range.endExclusive.toString())
            .map { rows -> rows.map { CategoryShare(it.category.model(), it.total, it.count) } }

    override fun observeDailyTrend(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .trend(range.start.toString(), range.endExclusive.toString())
            .map { rows -> rows.map { DailyExpense(LocalDate.parse(it.day), it.total, it.count) } }

    override fun monthly(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .monthly(range.start.toString(), range.endExclusive.toString())
            .map { LedgerTotals(it.income, it.expense) }

    override fun daily(handle: LedgerHandle, range: MonthRange) =
        handle.session.database.statistics()
            .daily(range.start.toString(), range.endExclusive.toString())
            .map { rows ->
                rows.associate { LocalDate.parse(it.day) to LedgerTotals(it.income, it.expense) }
            }
}
