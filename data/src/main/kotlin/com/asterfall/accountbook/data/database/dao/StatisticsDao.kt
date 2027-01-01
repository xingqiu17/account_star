package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.ExpenseSummary
import kotlinx.coroutines.flow.Flow

internal data class TotalsRow(val income: Long, val expense: Long)
internal data class DayRow(val day: String, val income: Long, val expense: Long)

internal data class ExpenseDayRow(val day: String, val total: Long, val count: Long)
internal data class ShareRow(
    @Embedded val category: CategoryEntity,
    val total: Long,
    val count: Long
)

private const val EXPENSE_MONTH = MONTH_SQL + " AND c.type='EXPENSE' "

private const val TOTALS = """
    COALESCE(SUM(CASE WHEN c.type='INCOME' THEN t.amount_fen ELSE 0 END),0) AS income,
    COALESCE(SUM(CASE WHEN c.type='EXPENSE' THEN t.amount_fen ELSE 0 END),0) AS expense
"""

@Dao
internal interface StatisticsDao {
    @RawQuery
    suspend fun periods(query: SupportSQLiteQuery): List<PeriodRow>

    @RawQuery
    suspend fun names(query: SupportSQLiteQuery): List<NameRow>

    @RawQuery
    suspend fun large(query: SupportSQLiteQuery): List<LedgerRow>

    @RawQuery
    suspend fun selected(query: SupportSQLiteQuery): List<SelectedRow>

    @RawQuery(observedEntities = [TransactionEntity::class, CategoryEntity::class])
    fun summary(query: SupportSQLiteQuery): Flow<ExpenseSummary>

    @RawQuery(observedEntities = [TransactionEntity::class, CategoryEntity::class])
    fun matchedDays(query: SupportSQLiteQuery): Flow<List<ExpenseDayRow>>

    @Query(
        "SELECT c.*, SUM(t.amount_fen) AS total, COUNT(*) AS count" + EXPENSE_MONTH +
            "GROUP BY t.category_id ORDER BY total DESC, c.id ASC"
    )
    fun shares(start: String, end: String): Flow<List<ShareRow>>

    @Query(
        "SELECT t.transaction_date AS day, SUM(t.amount_fen) AS total, COUNT(*) AS count" +
            EXPENSE_MONTH + "GROUP BY t.transaction_date ORDER BY t.transaction_date ASC"
    )
    fun trend(start: String, end: String): Flow<List<ExpenseDayRow>>

    @Query("SELECT " + TOTALS + MONTH_SQL)
    fun monthly(start: String, end: String): Flow<TotalsRow>

    @Query(
        "SELECT t.transaction_date AS day, " + TOTALS + MONTH_SQL +
            " GROUP BY t.transaction_date ORDER BY t.transaction_date DESC"
    )
    fun daily(start: String, end: String): Flow<List<DayRow>>
}
