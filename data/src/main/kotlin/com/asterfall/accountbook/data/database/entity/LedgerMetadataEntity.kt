package com.asterfall.accountbook.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "ledger_metadata")
internal data class LedgerMetadataEntity(
    @PrimaryKey val id: Long,
    val revision: Long,
    @ColumnInfo(name = "ledger_id") val ledgerId: String,
    @ColumnInfo(name = "recovery_key") val recoveryKey: String
)
