package com.asterfall.accountbook.data.database.dao

import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryQueryTest {
    @Test
    fun categoriesAreOrderedWithoutTransactionsAndCountsAreScopedToOneId() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.execute(
                    "CREATE TABLE categories(id INTEGER, is_enabled INTEGER, sort_order INTEGER)"
                )
                sql.execute("INSERT INTO categories VALUES (1,0,0),(4,1,2),(3,1,1),(2,1,2)")
                // 此时尚无流水表，网格查询不能依赖流水。
                sql.executeQuery(ALL_CATEGORIES).use { rows ->
                    val ids = buildList { while (rows.next()) add(rows.getInt("id")) }
                    assertEquals(listOf(3, 2, 4, 1), ids)
                }
                sql.execute("CREATE TABLE transactions(category_id INTEGER)")
                sql.execute("INSERT INTO transactions VALUES (2),(4),(2)")
            }
            db.prepareStatement(CATEGORY_TRANSACTION_COUNT).use { query ->
                fun count(id: Long): Int {
                    query.setLong(1, id)
                    return query.executeQuery().use { rows ->
                        check(rows.next())
                        rows.getInt(1)
                    }
                }
                assertEquals(2, count(2))
                assertEquals(1, count(4))
                assertEquals(0, count(3))
            }
        }
    }
}
