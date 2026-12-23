package com.asterfall.accountbook.data.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2).use { db ->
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
}
