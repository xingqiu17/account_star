package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Query
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.NameGroup
import kotlinx.coroutines.flow.Flow

private const val GROUPS = """
    SELECT t.category_id AS categoryId, MIN(t.name) AS name,
        t.normalized_name AS normalizedName, COUNT(*) AS count, SUM(t.amount_fen) AS fen
    FROM transactions t JOIN categories c ON c.id=t.category_id
    WHERE c.type=:type
"""
private const val GROUP_ORDER = """
    GROUP BY t.category_id, t.normalized_name
    ORDER BY count DESC, t.normalized_name, t.category_id
"""
internal const val NAME_GROUPS = GROUPS + GROUP_ORDER
internal const val MATCHING_GROUPS = GROUPS + " AND t.normalized_name=:key " + GROUP_ORDER

// 与逐笔编辑一样递增修改时间，防止旧的自动记账回调撤销或改写已迁移的记录。
internal const val MOVE_CATEGORY = """
    UPDATE transactions SET category_id=:target, updated_at=MAX(updated_at+1,:now)
    WHERE category_id=:source
"""
internal const val MOVE_NAME = MOVE_CATEGORY + " AND normalized_name=:key"

@Dao
internal interface CategoryTransferDao {
    @Query(NAME_GROUPS)
    fun groups(type: TransactionType): Flow<List<NameGroup>>

    @Query(MATCHING_GROUPS)
    fun matching(type: TransactionType, key: String): List<NameGroup>

    @Query(MOVE_NAME)
    fun moveName(source: Long, target: Long, key: String, now: Long): Int

    @Query(MOVE_CATEGORY)
    fun moveAll(source: Long, target: Long, now: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM capture_mappings WHERE target_category_id=:id)")
    fun mapped(id: Long): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE category_id=:id)")
    fun hasEntries(id: Long): Boolean

    @Query("DELETE FROM categories WHERE id=:id AND is_preset=0")
    fun delete(id: Long): Int
}
