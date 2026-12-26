package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow

@Dao
internal interface CaptureMappingDao {
    @Query("SELECT * FROM capture_mappings WHERE type=:type ORDER BY id DESC")
    fun observe(type: TransactionType): Flow<List<CaptureMappingEntity>>

    @Query(
        """SELECT * FROM capture_mappings
        WHERE type=:type AND normalized_source_name=:normalizedSourceName"""
    )
    fun find(type: TransactionType, normalizedSourceName: String): CaptureMappingEntity?

    @Query("SELECT * FROM capture_mappings WHERE id=:id")
    fun byId(id: Long): CaptureMappingEntity?

    @Insert
    fun insert(mapping: CaptureMappingEntity): Long

    @Update
    fun update(mapping: CaptureMappingEntity): Int

    @Query("DELETE FROM capture_mappings WHERE id=:id")
    fun delete(id: Long): Int
}
