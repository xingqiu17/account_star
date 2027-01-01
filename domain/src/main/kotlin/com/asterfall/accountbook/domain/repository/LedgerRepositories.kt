package com.asterfall.accountbook.domain.repository

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

sealed interface LedgerSessionEvent {
    data class Replaced(val newHandle: LedgerHandle) : LedgerSessionEvent
    data class Fault(val error: AppError) : LedgerSessionEvent
}

// 只代表本次打开，禁止跨重开沿用或根据持久标识重建。
interface LedgerHandle {
    val isReplaced: Boolean get() = false
    val invalidation: Flow<AppError>
    val events: Flow<LedgerSessionEvent> get() = invalidation.map { LedgerSessionEvent.Fault(it) }
}

interface LedgerAccess {
    suspend fun open(): AppResult<LedgerHandle>
    suspend fun close(handle: LedgerHandle)
}

data class NewTransaction(
    val amount: Money,
    val categoryId: Long,
    val type: TransactionType,
    val name: String,
    val date: LocalDate
)

data class UpdateTransaction(
    val id: Long,
    val expectedUpdatedAt: Long,
    val amount: Money,
    val categoryId: Long,
    val type: TransactionType,
    val name: String,
    val date: LocalDate
) {
    fun unchanged(row: Transaction) = row.category.id == categoryId && row.category.type == type &&
        row.amount == amount && row.name == name && row.date == date
}

interface TransactionRepository {
    fun searchExpenses(handle: LedgerHandle, filter: ExpenseFilter): Flow<PagingData<Transaction>>
    suspend fun getById(handle: LedgerHandle, id: Long): AppResult<Transaction>
    suspend fun update(handle: LedgerHandle, command: UpdateTransaction): AppResult<Long>
    suspend fun delete(handle: LedgerHandle, id: Long): AppResult<Unit>
    suspend fun add(handle: LedgerHandle, entry: NewTransaction): AppResult<Long>
    fun pages(handle: LedgerHandle, range: MonthRange): Flow<PagingData<Transaction>>
    fun names(handle: LedgerHandle, categoryId: Long): Flow<List<String>>
}

data class CategoryItem(val category: Category, val transactionCount: Long)

sealed interface CategorySaveResult {
    data class Saved(val id: Long) : CategorySaveResult
    data class DuplicateDisabled(val existingId: Long) : CategorySaveResult
    data class Failed(val error: AppError) : CategorySaveResult
}

interface CategoryRepository : CategoryTransfers {
    suspend fun reorder(
        handle: LedgerHandle,
        type: TransactionType,
        orderedIds: List<Long>
    ): AppResult<Unit>
    fun enabled(handle: LedgerHandle): Flow<List<Category>>
    fun observeAll(handle: LedgerHandle): Flow<List<Category>>
    suspend fun usage(handle: LedgerHandle, categoryId: Long): CategoryUsage
    fun observeAllWithCount(handle: LedgerHandle): Flow<List<CategoryItem>>
    suspend fun create(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME
    ): CategorySaveResult
    suspend fun update(
        handle: LedgerHandle,
        id: Long,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ): CategorySaveResult
    suspend fun rename(handle: LedgerHandle, id: Long, name: String): CategorySaveResult
    suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean): AppResult<Unit>
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

interface SettingsRepository {
    fun observeTheme(): Flow<ThemeMode>
    suspend fun setTheme(mode: ThemeMode)
}

interface StatisticsRepository {
    fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter): Flow<ExpenseSummary>
    fun observeSearchDailyTotals(
        handle: LedgerHandle,
        filter: ExpenseFilter
    ): Flow<Map<LocalDate, Long>>
    fun observeCategoryShare(handle: LedgerHandle, range: MonthRange): Flow<List<CategoryShare>>
    fun observeDailyTrend(handle: LedgerHandle, range: MonthRange): Flow<List<DailyExpense>>
    fun monthly(handle: LedgerHandle, range: MonthRange): Flow<LedgerTotals>
    fun daily(handle: LedgerHandle, range: MonthRange): Flow<Map<LocalDate, LedgerTotals>>
}
