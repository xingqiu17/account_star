package com.asterfall.accountbook.domain.usecase.ledger

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.Flow

data class MonthlyLedger(
    val pages: Flow<PagingData<Transaction>>,
    val monthly: Flow<LedgerTotals>,
    val daily: Flow<Map<LocalDate, LedgerTotals>>
)

class ObserveMonthlyLedgerUseCase(
    private val transactions: TransactionRepository,
    private val statistics: StatisticsRepository
) {
    operator fun invoke(handle: LedgerHandle, month: YearMonth): MonthlyLedger {
        val range = MonthRange(month)
        return MonthlyLedger(
            transactions.pages(handle, range),
            statistics.monthly(handle, range),
            statistics.daily(handle, range)
        )
    }
}
