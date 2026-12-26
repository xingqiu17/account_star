package com.asterfall.accountbook.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.database.dao.CaptureMappingDao
import com.asterfall.accountbook.data.database.dao.CategoryDao
import com.asterfall.accountbook.data.database.dao.LedgerMetadataDao
import com.asterfall.accountbook.data.database.dao.StatisticsDao
import com.asterfall.accountbook.data.database.dao.TransactionDao
import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.LedgerMetadataEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity

internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE categories ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            """WITH ranked AS (
                SELECT id, ROW_NUMBER() OVER (PARTITION BY type ORDER BY is_preset DESC, id) - 1 AS position
                FROM categories
            ) UPDATE categories SET sort_order = (SELECT position FROM ranked WHERE ranked.id = categories.id)"""
        )
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE capture_mappings (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                type TEXT NOT NULL,
                source_name TEXT NOT NULL,
                normalized_source_name TEXT NOT NULL,
                target_name TEXT,
                target_category_id INTEGER,
                FOREIGN KEY(target_category_id) REFERENCES categories(id) ON DELETE RESTRICT
            )"""
        )
        db.execSQL(
            "CREATE UNIQUE INDEX uq_capture_mappings_type_source " +
                "ON capture_mappings(type, normalized_source_name)"
        )
        db.execSQL(
            "CREATE INDEX idx_capture_mappings_category ON capture_mappings(target_category_id)"
        )
    }
}

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        LedgerMetadataEntity::class,
        CaptureMappingEntity::class
    ],
    version = 3,
    exportSchema = true
)
internal abstract class LedgerDatabase : RoomDatabase() {
    abstract fun categories(): CategoryDao
    abstract fun mappingDao(): CaptureMappingDao
    abstract fun transactions(): TransactionDao
    abstract fun metadata(): LedgerMetadataDao
    abstract fun statistics(): StatisticsDao
}
