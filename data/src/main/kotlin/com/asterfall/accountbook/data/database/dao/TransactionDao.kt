package com.asterfall.accountbook.data.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

internal data class LedgerRow(
    @Embedded val entry: TransactionEntity,
    @Embedded(prefix = "c_") val category: CategoryEntity
)

internal const val MONTH_SQL = """
    FROM transactions AS t JOIN categories AS c ON c.id=t.category_id
    WHERE t.transaction_date >= :start AND t.transaction_date < :end
"""

@Dao
internal interface TransactionDao {
    @Insert
    fun insert(entry: TransactionEntity): Long

    @Query(
        """SELECT t.*, c.id AS c_id, c.type AS c_type, c.name AS c_name,
            c.normalized_name AS c_normalized_name, c.icon_key AS c_icon_key,
            c.is_enabled AS c_is_enabled, c.is_preset AS c_is_preset """ +
            MONTH_SQL + " ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC"
    )
    fun pages(start: String, end: String): PagingSource<Int, LedgerRow>

    // 计数覆盖整组，原名取同组按交易日期、创建时间、ID 排在最前的一笔。
    @Query(
        """
        SELECT name FROM (
            SELECT t.name, t.transaction_date, t.created_at, t.id,
                COUNT(*) OVER (PARTITION BY t.normalized_name) AS uses,
                ROW_NUMBER() OVER (PARTITION BY t.normalized_name
                    ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC) AS position
            FROM transactions AS t JOIN categories AS c ON c.id=t.category_id
            WHERE t.category_id=:categoryId AND c.type='EXPENSE' AND c.is_enabled=1
        ) WHERE position=1
        ORDER BY uses DESC, transaction_date DESC, created_at DESC, id DESC LIMIT 10
        """
    )
    fun names(categoryId: Long): Flow<List<String>>
}
