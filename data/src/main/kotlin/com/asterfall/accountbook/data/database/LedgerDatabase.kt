package com.asterfall.accountbook.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.asterfall.accountbook.data.database.dao.CategoryDao
import com.asterfall.accountbook.data.database.dao.LedgerMetadataDao
import com.asterfall.accountbook.data.database.dao.StatisticsDao
import com.asterfall.accountbook.data.database.dao.TransactionDao
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.LedgerMetadataEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity

@Database(
    entities = [CategoryEntity::class, TransactionEntity::class, LedgerMetadataEntity::class],
    version = 1,
    exportSchema = true
)
internal abstract class LedgerDatabase : RoomDatabase() {
    abstract fun categories(): CategoryDao
    abstract fun transactions(): TransactionDao
    abstract fun metadata(): LedgerMetadataDao
    abstract fun statistics(): StatisticsDao
}
