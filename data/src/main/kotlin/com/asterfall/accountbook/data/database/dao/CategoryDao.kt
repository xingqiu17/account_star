package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow

internal data class CountedCategory(@Embedded val category: CategoryEntity, val total: Long)

@Dao
internal interface CategoryDao {
    @Query("SELECT * FROM categories WHERE is_enabled=1 ORDER BY is_preset DESC, id")
    fun enabled(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE id=:id")
    fun find(id: Long): CategoryEntity?

    @Query(
        """SELECT c.*, COUNT(t.id) AS total FROM categories c
        LEFT JOIN transactions t ON t.category_id=c.id GROUP BY c.id
        ORDER BY c.is_enabled DESC, c.is_preset DESC, c.id ASC"""
    )
    fun allWithCount(): Flow<List<CountedCategory>>

    @Query("SELECT * FROM categories WHERE type=:type AND normalized_name=:normalized")
    fun matching(type: TransactionType, normalized: String): CategoryEntity?

    @Query("SELECT COUNT(*) FROM categories WHERE type=:type AND is_enabled=1")
    fun enabledCount(type: TransactionType): Int

    @Insert
    fun insert(category: CategoryEntity): Long

    @Query("UPDATE categories SET name=:name, normalized_name=:normalized WHERE id=:id")
    fun rename(id: Long, name: String, normalized: String): Int

    @Query("UPDATE categories SET is_enabled=:enabled WHERE id=:id")
    fun setEnabled(id: Long, enabled: Boolean): Int
}
