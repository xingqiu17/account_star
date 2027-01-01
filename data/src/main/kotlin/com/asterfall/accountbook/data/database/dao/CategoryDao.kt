package com.asterfall.accountbook.data.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryUsage
import kotlinx.coroutines.flow.Flow

internal const val ALL_CATEGORIES =
    "SELECT * FROM categories ORDER BY is_enabled DESC, sort_order ASC, id ASC"
internal const val CATEGORY_TRANSACTION_COUNT =
    "SELECT COUNT(*) FROM transactions WHERE category_id = :categoryId"

internal data class CountedCategory(@Embedded val category: CategoryEntity, val total: Long)

internal data class CategoryPosition(val id: Long, @ColumnInfo(name = "sort_order") val order: Int)

@Dao
internal interface CategoryDao : CategoryOrderDao {
    @Query("SELECT * FROM categories WHERE is_enabled=1 ORDER BY sort_order ASC, id ASC")
    fun enabled(): Flow<List<CategoryEntity>>

    @Query(ALL_CATEGORIES)
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query(
        "SELECT (" + CATEGORY_TRANSACTION_COUNT + ") AS count, " +
            "EXISTS(SELECT 1 FROM capture_mappings WHERE target_category_id=:categoryId) AS mapped"
    )
    suspend fun usage(categoryId: Long): CategoryUsage

    @Query("SELECT * FROM categories WHERE id=:id")
    fun find(id: Long): CategoryEntity?

    @Query(
        """SELECT c.*, COUNT(t.id) AS total FROM categories c
        LEFT JOIN transactions t ON t.category_id=c.id GROUP BY c.id
        ORDER BY c.is_enabled DESC, c.sort_order ASC, c.id ASC"""
    )
    fun allWithCount(): Flow<List<CountedCategory>>

    @Query("SELECT * FROM categories WHERE type=:type AND normalized_name=:normalized")
    fun matching(type: TransactionType, normalized: String): CategoryEntity?

    @Query("SELECT COUNT(*) FROM categories WHERE type=:type AND is_enabled=1")
    fun enabledCount(type: TransactionType): Int

    @Insert
    fun insert(category: CategoryEntity): Long

    @Update
    fun update(category: CategoryEntity): Int

    @Query("UPDATE categories SET is_enabled=:enabled, sort_order=:position WHERE id=:id")
    fun setEnabled(id: Long, enabled: Boolean, position: Int): Int
}

internal interface CategoryOrderDao {
    @Query(
        """SELECT MAX(sort_order) FROM categories
        WHERE type=:type AND (:enabledOnly=0 OR is_enabled=1)"""
    )
    fun maxOrder(type: TransactionType, enabledOnly: Boolean): Int?

    @Query(
        """SELECT * FROM categories WHERE type=:type AND (:enabledOnly=0 OR is_enabled=1)
        ORDER BY sort_order,id"""
    )
    fun ordered(type: TransactionType, enabledOnly: Boolean): List<CategoryEntity>

    @Update(entity = CategoryEntity::class)
    fun updateOrder(positions: List<CategoryPosition>): Int
}
