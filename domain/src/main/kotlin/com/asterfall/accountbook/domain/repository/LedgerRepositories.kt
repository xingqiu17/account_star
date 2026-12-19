package com.asterfall.accountbook.domain.repository

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

// 只代表本次打开，禁止跨重开沿用或根据持久标识重建。
interface LedgerHandle {
    val invalidation: Flow<AppError>
}

interface LedgerAccess {
    suspend fun open(): AppResult<LedgerHandle>
    suspend fun close()
}

data class NewTransaction(
    val amount: Money,
    val categoryId: Long,
    val type: TransactionType,
    val name: String,
    val date: LocalDate
)

interface TransactionRepository {
    suspend fun add(handle: LedgerHandle, entry: NewTransaction): AppResult<Long>
    fun pages(handle: LedgerHandle, range: MonthRange): Flow<PagingData<Transaction>>
    fun names(handle: LedgerHandle, categoryId: Long): Flow<List<String>>
}

interface CategoryRepository {
    fun enabled(handle: LedgerHandle): Flow<List<Category>>
}

interface StatisticsRepository {
    fun monthly(handle: LedgerHandle, range: MonthRange): Flow<LedgerTotals>
    fun daily(handle: LedgerHandle, range: MonthRange): Flow<Map<LocalDate, LedgerTotals>>
}
