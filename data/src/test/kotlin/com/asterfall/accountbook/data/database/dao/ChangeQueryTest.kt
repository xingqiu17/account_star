package com.asterfall.accountbook.data.database.dao

import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.EvidenceFilter
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("MagicNumber")
class ChangeQueryTest {
    private val spans = ChangeWindow.at(
        YearMonth.of(2026, 7),
        Baseline.THREE,
        LocalDate.of(2026, 7, 15)
    ).spans

    private fun fixture(block: Connection.() -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE ledger_metadata(id INTEGER,revision INTEGER)")
                it.execute("INSERT INTO ledger_metadata VALUES(1,42)")
                it.execute(
                    """CREATE TABLE categories(id INTEGER PRIMARY KEY,type TEXT,name TEXT,
                    normalized_name TEXT,icon_key TEXT,original_icon_key TEXT,icon_display_mode TEXT,
                    original_icon_display_mode TEXT,is_enabled INTEGER,is_preset INTEGER,sort_order INTEGER)"""
                )
                it.execute(
                    """INSERT INTO categories(id,type,is_enabled) VALUES
                    (1,'EXPENSE',0),(2,'EXPENSE',1),(3,'INCOME',1)"""
                )
                it.execute(
                    """CREATE TABLE transactions(id INTEGER PRIMARY KEY,category_id INTEGER,
                    transaction_date TEXT,created_at INTEGER,name TEXT,normalized_name TEXT,amount_fen INTEGER)"""
                )
                it.execute(
                    """INSERT INTO transactions VALUES
                    (1,1,'2026-07-15',1,'KFC','kfc',100),(2,1,'2026-07-15',1,' kfc ','kfc',100),
                    (3,2,'2026-06-10',4,'KFC','kfc',200),(4,1,'2026-06-20',5,'KFC','kfc',99900),
                    (5,1,'2026-05-10',6,'KFC','kfc',300),(6,1,'2026-04-01',7,'地铁','地铁',400),
                    (7,1,'2026-04-01',8,'地铁站便利店','地铁站便利店',500),
                    (8,3,'2026-07-10',9,'退款','退款',600),(9,1,'2026-07-16',1,'KFC','kfc',700)"""
                )
            }
            db.block()
        }
    }

    private fun <T> Connection.read(query: ChangeSql, map: (ResultSet) -> T) =
        prepareStatement(query.sql).use { statement ->
            query.args.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
            statement.executeQuery().use { rows ->
                buildList { while (rows.next()) add(map(rows)) }
            }
        }

    @Test
    fun lowerBoundNeverQueriesEarlierMonths() = fixture {
        createStatement().use {
            it.execute("INSERT INTO transactions VALUES (10,1,'1999-12-15',1,'旧','旧',1)")
        }
        val first = ChangeWindow.at(
            YearMonth.of(2000, 1),
            Baseline.THREE,
            LocalDate.of(2000, 1, 15)
        )
        assertTrue(read(ChangeQuery(first.spans).categories()) { it.getLong("fen") }.isEmpty())
        assertTrue(read(ChangeQuery(first.previous).names()) { it.getLong("fen") }.isEmpty())
    }

    @Test
    fun rangesAndExactEvidenceUseSamePredicates() = fixture {
        val query = ChangeQuery(spans)
        val totals = read(query.categories()) { it.getLong("fen") }
        val names = read(query.names()) { it.getString("original") to it.getLong("fen") }
        assertEquals(1600L, totals.sum())
        assertEquals(totals.sum(), names.sumOf { it.second })
        assertEquals(500L, names.filter { it.first == " kfc " }.sumOf { it.second })
        fun matches(name: String) =
            read(query.rows(EvidenceFilter(spans, 42, Evidence(1, name)))) { it.getLong("id") }
        assertEquals(listOf(2L, 1L, 5L), matches("kfc"))
        assertEquals(listOf(6L), matches("地铁"))
        assertEquals(listOf(7L), read(query.large(500)) { it.getLong("id") })
        assertEquals(
            setOf(1L, 2L, 5L),
            read(query.selected(setOf(1, 2, 4, 5, 8, 9))) {
                it.getLong("id")
            }.toSet()
        )
    }

    @Test
    fun largeSelectionIsAppliedOnceAcrossPagesAndAggregates() = fixture {
        createStatement().use {
            it.execute(
                """WITH RECURSIVE ids(x) AS (SELECT 10 UNION ALL SELECT x+1 FROM ids WHERE x<100009)
                INSERT INTO transactions SELECT x,1,'2026-07-15',1,'KFC','kfc',100 FROM ids"""
            )
        }
        val excluded = (10L..99909L).toSet() + 2L
        val query = ChangeQuery(spans, excluded)
        val filter = EvidenceFilter(spans, 42, excluded = excluded)
        val rows = query.rows(filter)
        assertTrue(rows.args.size < 999)
        val paged = (0..3).flatMap { page ->
            read(ChangeSql(rows.sql + " LIMIT 30 OFFSET ${page * 30}", rows.args)) {
                it.getLong("id") to it.getLong("amount_fen")
            }
        }
        assertEquals(105, paged.size)
        assertEquals(105, paged.distinct().size)
        assertEquals(11500L, paged.sumOf { it.second })
        assertEquals(11500L, read(query.categories()) { it.getLong("fen") }.sum())
        assertEquals(11500L, read(query.names()) { it.getLong("fen") }.sum())
        assertEquals(99901, read(ChangeQuery(spans).selected(excluded)) { it.getLong("id") }.size)
        assertEquals(
            100L,
            read(query.rows(filter.copy(evidence = Evidence(1, transactionId = 1)))) {
                it.getLong("amount_fen")
            }.single()
        )
        assertEquals(
            100006,
            read(ChangeQuery(spans).rows(EvidenceFilter(spans, 42))) {
                it.getLong("id")
            }.size
        )
    }

    @Test
    fun changesInvalidateOldEvidenceAndSelection() = fixture {
        val query = ChangeQuery(spans)
        createStatement().use {
            it.execute("DELETE FROM transactions WHERE id=1")
            it.execute("UPDATE transactions SET category_id=3 WHERE id=2")
            it.execute("UPDATE transactions SET transaction_date='2025-04-01' WHERE id=3")
            it.execute(
                "UPDATE transactions SET amount_fen=111,category_id=2,name='A',normalized_name='a' WHERE id=5"
            )
            it.execute("UPDATE ledger_metadata SET revision=43")
        }
        assertTrue(read(query.rows(EvidenceFilter(spans, 42))) { it.getLong("id") }.isEmpty())
        assertEquals(listOf(111L), read(query.selected(setOf(1, 2, 3, 5))) { it.getLong("fen") })
        val updated = query.rows(EvidenceFilter(spans, 43, Evidence(2, "a")))
        assertEquals(listOf(5L), read(updated) { it.getLong("id") })
    }
}
