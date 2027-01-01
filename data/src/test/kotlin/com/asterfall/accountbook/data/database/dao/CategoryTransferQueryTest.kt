package com.asterfall.accountbook.data.database.dao

import java.sql.Connection
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryTransferQueryTest {
    private fun fixture(block: Connection.() -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE categories(id INTEGER, type TEXT)")
                it.execute("INSERT INTO categories VALUES (1,'EXPENSE'),(2,'EXPENSE'),(3,'INCOME')")
                it.execute(
                    """CREATE TABLE transactions(category_id INTEGER, name TEXT,
                    normalized_name TEXT, amount_fen INTEGER, updated_at INTEGER)"""
                )
                it.execute(
                    """INSERT INTO transactions VALUES (1,'ABC','abc',100,1),(1,' abc','abc',200,5),
                    (1,'ABCD','abcd',300,1),(2,'Abc','abc',400,1),(3,'ABC','abc',500,1)"""
                )
            }
            db.block()
        }
    }

    @Test
    fun groupsByDirectionCategoryAndExactNormalizedName() = fixture {
        prepareStatement(NAME_GROUPS).use { query ->
            query.setString(1, "EXPENSE")
            val totals = query.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(rows.getInt("count") to rows.getLong("fen"))
                }
            }
            assertEquals(listOf(2 to 300L, 1 to 400L, 1 to 300L), totals)
        }
        prepareStatement(MATCHING_GROUPS).use { query ->
            query.setString(1, "EXPENSE")
            query.setString(2, "abc")
            val ids = query.executeQuery().use { rows ->
                buildList { while (rows.next()) add(rows.getLong("categoryId")) }
            }
            assertEquals(listOf(1L, 2L), ids)
        }
    }

    @Test
    fun nameAndCategoryMovesPreserveOriginalFieldsAndMarkEdits() = fixture {
        prepareStatement(MOVE_NAME).use { query ->
            query.setLong(1, 2)
            query.setLong(2, 4)
            query.setLong(3, 1)
            query.setString(4, "abc")
            assertEquals(2, query.executeUpdate())
        }
        createStatement().use {
            it.executeQuery(
                "SELECT category_id,name,amount_fen,updated_at FROM transactions ORDER BY rowid"
            )
                .use { rows ->
                    val values = buildList {
                        while (rows.next()) add((1..4).map(rows::getString))
                    }
                    assertEquals(listOf("2", "ABC", "100", "4"), values[0])
                    assertEquals(listOf("2", " abc", "200", "6"), values[1])
                    assertEquals(listOf("1", "ABCD", "300", "1"), values[2])
                    assertEquals(listOf("2", "Abc", "400", "1"), values[3])
                    assertEquals(listOf("3", "ABC", "500", "1"), values[4])
                }
        }
        prepareStatement(MOVE_CATEGORY).use { query ->
            query.setLong(1, 2)
            query.setLong(2, 6)
            query.setLong(3, 1)
            assertEquals(1, query.executeUpdate())
        }
    }
}
