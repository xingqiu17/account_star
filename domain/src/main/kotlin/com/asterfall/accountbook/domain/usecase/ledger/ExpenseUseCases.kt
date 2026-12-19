package com.asterfall.accountbook.domain.usecase.ledger

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow

data class ExpenseSearch(
    val pages: Flow<PagingData<Transaction>>,
    val summary: Flow<ExpenseSummary>,
    val daily: Flow<Map<LocalDate, Long>>
)

class SearchExpensesUseCase(
    private val transactions: TransactionRepository,
    private val statistics: StatisticsRepository,
    private val calendar: LedgerCalendar
) {
    operator fun invoke(handle: LedgerHandle, input: ExpenseFilter): AppResult<ExpenseSearch> {
        val keyword = NameRules.searchKeyword(input.keyword)
        return when {
            keyword is AppResult.Failure -> keyword

            !input.validDates(calendar.today()) -> AppResult.Failure(AppError.INVALID_DATE)

            else -> {
                val filter = input.copy(
                    keyword = (keyword as AppResult.Success).data,
                    categoryIds = input.categoryIds.toSet()
                )
                val results = ExpenseSearch(
                    transactions.searchExpenses(handle, filter),
                    statistics.observeExpenseSummary(handle, filter),
                    statistics.observeSearchDailyTotals(handle, filter)
                )
                AppResult.Success(results)
            }
        }
    }
}

data class ChartStreams(val shares: Flow<List<CategoryShare>>, val trend: Flow<List<DailyExpense>>)

class ObserveChartsUseCase(private val statistics: StatisticsRepository) {
    operator fun invoke(handle: LedgerHandle, month: YearMonth): ChartStreams {
        val range = MonthRange(month)
        return ChartStreams(
            statistics.observeCategoryShare(handle, range),
            statistics.observeDailyTrend(handle, range)
        )
    }
}
