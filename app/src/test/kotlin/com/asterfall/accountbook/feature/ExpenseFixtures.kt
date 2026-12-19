package com.asterfall.accountbook.feature

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

internal object ExpenseSession : LedgerHandle {
    override val invalidation = emptyFlow<AppError>()
}

internal class SearchTransactions : TransactionRepository {
    val filters = mutableListOf<ExpenseFilter>()
    override fun searchExpenses(handle: LedgerHandle, filter: ExpenseFilter) =
        flowOf(PagingData.empty<Transaction>()).also { filters.add(filter) }

    override fun pages(handle: LedgerHandle, range: MonthRange) = error("unexpected")
    override fun names(handle: LedgerHandle, categoryId: Long) = error("unexpected")
    override suspend fun getById(handle: LedgerHandle, id: Long) = error("unexpected")
    override suspend fun delete(handle: LedgerHandle, id: Long) = error("unexpected")
    override suspend fun update(handle: LedgerHandle, command: UpdateTransaction) =
        error("unexpected")
    override suspend fun add(handle: LedgerHandle, entry: NewTransaction) = error("unexpected")
}

internal class ExpenseStats : StatisticsRepository {
    val summaries = mutableListOf<MutableSharedFlow<ExpenseSummary>>()
    val filters = mutableListOf<ExpenseFilter>()
    val shares = MutableStateFlow(emptyList<CategoryShare>())
    val days = MutableStateFlow(emptyList<DailyExpense>())
    val ranges = mutableListOf<MonthRange>()
    override fun monthly(handle: LedgerHandle, range: MonthRange) = emptyFlow<LedgerTotals>()
    override fun daily(handle: LedgerHandle, range: MonthRange) =
        emptyFlow<Map<LocalDate, LedgerTotals>>()

    override fun observeCategoryShare(handle: LedgerHandle, range: MonthRange) =
        shares.also { ranges.add(range) }
    override fun observeDailyTrend(handle: LedgerHandle, range: MonthRange) =
        days.also { ranges.add(range) }

    override fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter) =
        MutableSharedFlow<ExpenseSummary>(replay = 1).also {
            summaries.add(it)
            filters.add(filter)
        }

    override fun observeSearchDailyTotals(handle: LedgerHandle, filter: ExpenseFilter) =
        flowOf(emptyMap<LocalDate, Long>()).also { filters.add(filter) }
}
