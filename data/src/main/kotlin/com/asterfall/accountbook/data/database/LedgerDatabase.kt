package com.asterfall.accountbook.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.database.dao.CaptureMappingDao
import com.asterfall.accountbook.data.database.dao.CategoryDao
import com.asterfall.accountbook.data.database.dao.CategoryTransferDao
import com.asterfall.accountbook.data.database.dao.CustomIconDao
import com.asterfall.accountbook.data.database.dao.LedgerMetadataDao
import com.asterfall.accountbook.data.database.dao.StatisticsDao
import com.asterfall.accountbook.data.database.dao.TransactionDao
import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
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

internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val add = "ALTER TABLE categories ADD COLUMN"
        db.execSQL("$add original_icon_key TEXT NOT NULL DEFAULT ''")
        db.execSQL("$add icon_display_mode TEXT NOT NULL DEFAULT 'FOLLOW_THEME'")
        db.execSQL("$add original_icon_display_mode TEXT NOT NULL DEFAULT 'FOLLOW_THEME'")
        db.execSQL("UPDATE categories SET original_icon_key = icon_key")
        db.execSQL(
            """CREATE TABLE custom_icons (
                icon_key TEXT PRIMARY KEY NOT NULL,
                content_sha256 TEXT NOT NULL,
                default_display_mode TEXT NOT NULL,
                image_bytes BLOB NOT NULL,
                created_at INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE UNIQUE INDEX uq_custom_icons_sha256 ON custom_icons(content_sha256)")
    }
}

@Database(
    entities = [
        CategoryEntity::class,
        TransactionEntity::class,
        LedgerMetadataEntity::class,
        CaptureMappingEntity::class,
        CustomIconEntity::class
    ],
    version = 4,
    exportSchema = true
)
internal abstract class LedgerDatabase : RoomDatabase() {
    abstract fun categories(): CategoryDao
    abstract fun transfers(): CategoryTransferDao
    abstract fun customIcons(): CustomIconDao
    abstract fun mappingDao(): CaptureMappingDao
    abstract fun transactions(): TransactionDao
    abstract fun metadata(): LedgerMetadataDao
    abstract fun statistics(): StatisticsDao
}
