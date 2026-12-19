package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Query
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
internal interface CategoryDao {
    @Query("SELECT * FROM categories WHERE is_enabled=1 ORDER BY is_preset DESC, id")
    fun enabled(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE id=:id")
    fun find(id: Long): CategoryEntity?
}
