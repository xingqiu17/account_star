package com.asterfall.accountbook.data.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.rule.NameRules
import kotlinx.coroutines.flow.Flow

internal data class LedgerRow(
    @Embedded val entry: TransactionEntity,
    @Embedded(prefix = "c_") val category: CategoryEntity
)

internal const val ROW_SQL = """
    SELECT t.*, c.id AS c_id, c.type AS c_type, c.name AS c_name,
        c.normalized_name AS c_normalized_name, c.icon_key AS c_icon_key,
        c.original_icon_key AS c_original_icon_key, c.icon_display_mode AS c_icon_display_mode,
        c.original_icon_display_mode AS c_original_icon_display_mode,
        c.is_enabled AS c_is_enabled, c.is_preset AS c_is_preset, c.sort_order AS c_sort_order
    FROM transactions AS t JOIN categories AS c ON c.id=t.category_id
"""

internal const val MONTH_SQL = """
    FROM transactions AS t JOIN categories AS c ON c.id=t.category_id
    WHERE t.transaction_date >= :start AND t.transaction_date < :end
"""

@Dao
internal interface TransactionDao {
    @RawQuery(observedEntities = [TransactionEntity::class, CategoryEntity::class])
    fun search(query: SupportSQLiteQuery): PagingSource<Int, LedgerRow>

    @Insert
    fun insert(entry: TransactionEntity): Long

    @Query(ROW_SQL + " WHERE t.id=:id")
    fun find(id: Long): LedgerRow?

    // 复用当前 Room 写事务的连接，不把主键和创建时间放入 SET。
    fun update(db: SupportSQLiteDatabase, command: UpdateTransaction, updated: Long): Int {
        val sql = """UPDATE transactions SET category_id=?, name=?, normalized_name=?,
            amount_fen=?, transaction_date=?, updated_at=? WHERE id=?"""
        return db.compileStatement(sql).use {
            var index = 1
            it.bindLong(index++, command.categoryId)
            it.bindString(index++, command.name)
            it.bindString(index++, NameRules.normalize(command.name))
            it.bindLong(index++, command.amount.fen)
            it.bindString(index++, command.date.toString())
            it.bindLong(index++, updated)
            it.bindLong(index, command.id)
            it.executeUpdateDelete()
        }
    }

    @Query("DELETE FROM transactions WHERE id=:id")
    fun delete(id: Long): Int

    @Query(
        ROW_SQL + " WHERE t.transaction_date >= :start AND t.transaction_date < :end" +
            " ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC"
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
