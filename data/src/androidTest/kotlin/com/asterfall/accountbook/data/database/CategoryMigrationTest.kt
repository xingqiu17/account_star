package com.asterfall.accountbook.data.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class CategoryMigrationTest {
    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            LedgerDatabase::class.java
        )

    @Test
    fun migratesExportedV1SchemaWithoutChangingReferencesOrIndexes() {
        val name = "category-migration-test.db"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO categories VALUES(1,'EXPENSE','甲','甲','meal',0,1)")
            db.execSQL("INSERT INTO categories VALUES(3,'EXPENSE','乙','乙','meal',1,0)")
            db.execSQL("INSERT INTO categories VALUES(5,'EXPENSE','丙','丙','meal',1,1)")
            db.execSQL("INSERT INTO categories VALUES(7,'INCOME','丁','丁','salary',0,1)")
            db.execSQL("INSERT INTO transactions VALUES(9,3,'测试','测试',123,'2026-01-01',1,1)")
        }
        helper.runMigrationsAndValidate(name, 3, true, MIGRATION_1_2, MIGRATION_2_3).use { db ->
            verifySchemaObjects(db)
            db.verifySequences()
            db.query("SELECT * FROM capture_mappings").use { assertFalse(it.moveToFirst()) }
            fun values(sql: String) = db.query(sql).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.getInt(0)) }
            }
            assertEquals(
                listOf(2, 0, 1, 0),
                values("SELECT sort_order FROM categories ORDER BY id")
            )
            val query = "SELECT category_id FROM transactions WHERE id=9 AND amount_fen=123"
            assertEquals(listOf(3), values(query))
            db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        }
    }

    @Test
    fun migratesV3KeepingOriginalIconsAndDisabledMappingTargets() {
        val name = "icon-migration-test.db"
        helper.createDatabase(name, 3).use { db ->
            db.execSQL("INSERT INTO categories VALUES(7,'EXPENSE','甲','甲','meal',0,0,42)")
            db.execSQL("INSERT INTO capture_mappings VALUES(1,'EXPENSE','A','a',NULL,7)")
            verifySchemaObjects(db)
        }
        helper.runMigrationsAndValidate(name, 4, true, MIGRATION_3_4).use { db ->
            verifySchemaObjects(db)
            db.verifyIconReferences()
            db.query("SELECT * FROM custom_icons").use { assertFalse(it.moveToFirst()) }
            val sql = """SELECT original_icon_key,icon_display_mode,original_icon_display_mode
                FROM categories c JOIN capture_mappings m ON m.target_category_id=c.id
                WHERE c.id=7 AND sort_order=42 AND is_enabled=0"""
            db.query(sql).use {
                check(it.moveToFirst())
                assertEquals("meal", it.getString(0))
                assertEquals("FOLLOW_THEME", it.getString(1))
                assertEquals("FOLLOW_THEME", it.getString(2))
            }
        }
    }

    @Test
    fun migratesV2PreservingOrderAndEnforcingMappingConstraints() {
        val name = "mapping-migration-test.db"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO categories VALUES(7,'EXPENSE','甲','甲','meal',0,1,42)")
            verifySchemaObjects(db)
        }
        helper.runMigrationsAndValidate(name, 3, true, MIGRATION_2_3).use { db ->
            verifySchemaObjects(db)
            db.setForeignKeyConstraintsEnabled(true)
            db.query("SELECT sort_order FROM categories WHERE id=7").use {
                check(it.moveToFirst())
                assertEquals(42, it.getInt(0))
            }
            val insert = "INSERT INTO capture_mappings VALUES(NULL,'EXPENSE','A','a',NULL,7)"
            db.execSQL(insert)
            db.execSQL("INSERT INTO capture_mappings VALUES(NULL,'INCOME','a','a','乙',NULL)")
            assertThrows(SQLiteConstraintException::class.java) { db.execSQL(insert) }
            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL("DELETE FROM categories WHERE id=7")
            }
            db.verifySequences()
            db.execSQL("UPDATE sqlite_sequence SET seq=1 WHERE name='capture_mappings'")
            assertThrows(IllegalStateException::class.java) { db.verifySequences() }
        }
    }
}
