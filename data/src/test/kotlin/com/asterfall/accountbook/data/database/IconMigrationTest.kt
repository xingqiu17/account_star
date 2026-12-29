package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.counts
import com.asterfall.accountbook.data.database.dao.LIBRARY
import com.asterfall.accountbook.data.database.dao.REPLACE_ICON
import com.asterfall.accountbook.data.icon.iconRow
import com.asterfall.accountbook.data.icon.solid
import com.asterfall.accountbook.domain.repository.BookCounts
import java.sql.SQLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IconMigrationTest {
    @Test
    fun fromV1ThroughV4PreservesIdsPositionsAmountsMappingsAndIcons() = migratedLedger { sql, db ->
        db.verifySequences()
        db.verifyIconReferences()
        assertEquals(BookCounts(0, 1, 3, 1, 0), db.counts())
        val query = """SELECT c.id FROM categories c JOIN transactions t ON c.id=t.category_id
            JOIN capture_mappings m ON m.target_category_id=c.id
            WHERE c.sort_order=0 AND t.amount_fen=123 AND t.id=9 AND c.is_enabled=0"""
        db.query(query).use {
            assertTrue(it.moveToFirst())
            assertEquals(3, it.getInt(0))
        }
        val icons = """SELECT * FROM categories WHERE original_icon_key<>icon_key OR
            icon_display_mode<>'FOLLOW_THEME' OR original_icon_display_mode<>'FOLLOW_THEME'"""
        db.query(icons).use { assertFalse(it.moveToFirst()) }
        db.execSQL("INSERT INTO custom_icons VALUES('a','hash','FOLLOW_THEME',x'01',0)")
        assertThrows(SQLException::class.java) {
            sql.createStatement().use {
                it.execute("INSERT INTO custom_icons VALUES('b','hash','FOLLOW_THEME',x'02',0)")
            }
        }
    }

    @Test
    fun deleteRewritesAllPairsIncludingDisabledButUsageCountsOnlyCurrent() =
        migratedLedger { sql, db ->
            val icon = iconRow(solid(1))
            val key = icon.iconKey
            val insert = "INSERT INTO custom_icons VALUES(?,?,'ORIGINAL_COLOR',?,1)"
            sql.prepareStatement(insert).use {
                it.setString(1, key)
                it.setString(2, icon.contentSha256)
                it.setBytes(3, icon.imageBytes)
                it.executeUpdate()
            }
            fun checkUsage(expected: Boolean) {
                db.verifyIconReferences()
                sql.createStatement().executeQuery(LIBRARY).use {
                    assertTrue(it.next())
                    assertEquals(6, it.metaData.columnCount)
                    assertEquals(expected, it.getBoolean("inUse"))
                    assertEquals(icon.imageBytes.size, it.getInt("byteSize"))
                }
            }
            checkUsage(false)
            db.execSQL("UPDATE categories SET icon_key='$key' WHERE id=1")
            checkUsage(true)
            db.execSQL("UPDATE categories SET is_enabled=0 WHERE id=1")
            checkUsage(true)
            db.execSQL("UPDATE categories SET icon_key='meal', original_icon_key='$key' WHERE id=1")
            checkUsage(false)
            db.execSQL("UPDATE categories SET icon_key='$key' WHERE id=2")
            db.execSQL("UPDATE categories SET icon_key='$key', original_icon_key='$key' WHERE id=3")
            db.execSQL("UPDATE categories SET icon_display_mode='ORIGINAL_COLOR' WHERE id<>1")
            db.execSQL(
                "UPDATE categories SET original_icon_display_mode='ORIGINAL_COLOR' WHERE id<>2"
            )
            checkUsage(true)
            db.execSQL(REPLACE_ICON.replace(":key", "'$key'").replace(":fallback", "'fallback'"))
            checkUsage(false)
            db.execSQL("DELETE FROM custom_icons")
            db.verifyIconReferences()
            db.query("SELECT icon_key,original_icon_key FROM categories ORDER BY id").use { rows ->
                for (expected in listOf("meal", "salary", "fallback")) {
                    assertTrue(rows.moveToNext())
                    assertEquals(expected, rows.getString(0))
                    assertEquals(expected, rows.getString(1))
                }
            }
            db.execSQL("UPDATE categories SET original_icon_key='$key' WHERE id=1")
            assertThrows(IllegalArgumentException::class.java) { db.verifyIconReferences() }
        }
}
