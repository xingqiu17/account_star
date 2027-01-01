package com.asterfall.accountbook.data.database.dao

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
internal interface LedgerMetadataDao {
    @Query("SELECT revision FROM ledger_metadata WHERE id=1")
    fun revisions(): Flow<Long>

    @Query("SELECT revision FROM ledger_metadata WHERE id=1")
    suspend fun revision(): Long

    @Query(
        """UPDATE ledger_metadata SET revision=revision+1
        WHERE id=1 AND ledger_id=:ledgerId AND revision < 9223372036854775807"""
    )
    fun advance(ledgerId: String): Int
}
