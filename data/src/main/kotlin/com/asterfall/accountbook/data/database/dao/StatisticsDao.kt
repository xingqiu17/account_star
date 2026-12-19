package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

internal data class TotalsRow(val income: Long, val expense: Long)
internal data class DayRow(val day: String, val income: Long, val expense: Long)

private const val TOTALS = """
    COALESCE(SUM(CASE WHEN c.type='INCOME' THEN t.amount_fen ELSE 0 END),0) AS income,
    COALESCE(SUM(CASE WHEN c.type='EXPENSE' THEN t.amount_fen ELSE 0 END),0) AS expense
"""

@Dao
internal interface StatisticsDao {
    @Query("SELECT " + TOTALS + MONTH_SQL)
    fun monthly(start: String, end: String): Flow<TotalsRow>

    @Query(
        "SELECT t.transaction_date AS day, " + TOTALS + MONTH_SQL +
            " GROUP BY t.transaction_date ORDER BY t.transaction_date DESC"
    )
    fun daily(start: String, end: String): Flow<List<DayRow>>
}
