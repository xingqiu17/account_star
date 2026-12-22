package com.asterfall.accountbook.data.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteFullException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.OpenPlan
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LedgerBootstrapTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)

    private fun store(root: File = temp.root) = ActiveLedgerStore(
        File(root, "db/ledger.db"),
        File(root, "files/ledger"),
        File(root, "local")
    )

    @Test
    fun concurrentOpenSeedsOnceAndReopenKeepsChanges() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            val (one, two) = List(2) { async(Dispatchers.IO) { manager.open() } }.awaitAll()
            assertSame(one, two)
            manager.write(one) { db ->
                assertEquals(0L, db.scalar("SELECT revision FROM ledger_metadata"))
                assertEquals(0L, db.scalar("SELECT count(*) FROM transactions"))
                assertEquals(1L, db.scalar("PRAGMA foreign_keys"))
                val hidden = "SELECT count(*) FROM categories WHERE is_enabled=0 AND is_preset=1 " +
                    "AND icon_key='undefined' AND name='未定义'"
                assertEquals(2L, db.scalar(hidden))
                val rows = db.query(
                    "SELECT name, icon_key, type FROM categories WHERE is_enabled=1 AND is_preset=1 ORDER BY id"
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(
                                Triple(
                                    cursor.getString(0),
                                    cursor.getString(1),
                                    cursor.getString(2)
                                )
                            )
                        }
                    }
                }
                assertEquals(
                    PresetCategories.all.map {
                        Triple(it.name, it.iconKey, it.type.name)
                    },
                    rows
                )
                db.execSQL("UPDATE categories SET is_enabled=0 WHERE id=1")
                db.execSQL("UPDATE ledger_metadata SET revision=1")
            }
            manager.close()
            val next = manager.open()
            assertEquals(one.id, next.id)
            assertEquals(
                LedgerProblem.STALE_SESSION,
                failure {
                    manager.write(one) { error("stale") }
                }
            )
            manager.write(next) { db ->
                assertEquals(41L, db.scalar("SELECT count(*) FROM categories"))
                assertEquals(0L, db.scalar("SELECT is_enabled FROM categories WHERE id=1"))
                assertEquals(1L, db.scalar("SELECT revision FROM ledger_metadata"))
            }
        } finally {
            manager.close()
        }
    }

    @Test
    fun committedPendingStateCanBeReopenedButMismatchedFilesCannot() = runBlocking {
        val first = LedgerSessionManager(context, store())
        val second = LedgerSessionManager(context, store(temp.newFolder("second")))
        try {
            val id = first.open().id
            first.close()
            val locator = File(temp.root, "files/ledger/active")
            locator.writeText("pending:$id")
            assertEquals(id, first.open().id)
            assertEquals(OpenPlan.Existing(id, pending = false), store().inspect())
            first.close()
            locator.writeText("active:${second.open().id}")
            assertEquals(LedgerProblem.MISMATCH, failure { first.open() })
            assertTrue(store().database.isFile)
            locator.writeText("active:$id")
            assertEquals(id, first.open().id)
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun actualSchemaEnforcesIndexesAndForeignKey() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            manager.write(manager.open()) { db ->
                val indexes = "SELECT name FROM sqlite_master WHERE type='index' " +
                    "AND tbl_name IN ('categories','transactions')"
                val expected = setOf(
                    "uq_categories_type_name",
                    "idx_transactions_date_order",
                    "idx_transactions_category_date",
                    "idx_transactions_category_name_date"
                )
                db.query(indexes).use { rows ->
                    val actual = buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
                    assertEquals(expected, actual)
                }
                assertThrows(SQLiteConstraintException::class.java) {
                    db.execSQL(
                        "INSERT INTO categories(type,name,normalized_name," +
                            "icon_key,is_preset,is_enabled) " +
                            "SELECT type,name,normalized_name,icon_key,0,1 FROM categories WHERE id=1"
                    )
                }
                val insert =
                    "INSERT INTO transactions(category_id,name,normalized_name,amount_fen," +
                        "transaction_date,created_at,updated_at) " +
                        "VALUES(?,'test','test',1,'2026-01-01',1,1)"
                assertThrows(SQLiteConstraintException::class.java) {
                    db.execSQL(insert, arrayOf(-1))
                }
                db.execSQL(insert, arrayOf(1))
                assertThrows(SQLiteConstraintException::class.java) {
                    db.execSQL("DELETE FROM categories WHERE id=1")
                }
                assertEquals(1L, db.scalar("SELECT count(*) FROM transactions"))
            }
        } finally {
            manager.close()
        }
    }

    @Test
    fun missingTableWithUnchangedRoomHashBlocksReopen() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            val session = manager.open()
            manager.write(session) { it.execSQL("DROP TABLE transactions") }
            manager.close()
            repeat(2) {
                assertEquals(LedgerProblem.CORRUPT, failure { manager.open() })
                assertTrue(store().database.isFile)
            }
        } finally {
            manager.close()
        }
    }

    @Test
    fun locatorChangeDuringSessionBlocksWrites() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            val session = manager.open()
            val locator = File(temp.root, "files/ledger/active")
            locator.writeText("pending:${session.id}")
            val fault = failure { manager.write(session) { error("mismatch") } }
            assertEquals(LedgerProblem.MISMATCH, fault)
            assertEquals(fault, session.guard.invalidation.value)
        } finally {
            manager.close()
        }
    }

    @Test
    fun fullDiskRollsBackChangesAndAllowsRetry() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            val session = manager.open()
            val problem = failure {
                manager.write<Unit>(session) { db ->
                    db.execSQL("UPDATE categories SET is_enabled=0 WHERE id=1")
                    db.execSQL("UPDATE ledger_metadata SET revision=1")
                    throw SQLiteFullException()
                }
            }
            assertEquals(LedgerProblem.NO_SPACE, problem)
            manager.write(session) { db ->
                assertEquals(1L, db.scalar("SELECT is_enabled FROM categories WHERE id=1"))
                assertEquals(0L, db.scalar("SELECT revision FROM ledger_metadata"))
                db.execSQL("UPDATE ledger_metadata SET revision=1")
            }
            manager.close()
            manager.write(manager.open()) { db ->
                assertEquals(1L, db.scalar("SELECT revision FROM ledger_metadata"))
            }
        } finally {
            manager.close()
        }
    }

    @Test
    fun invalidatedDuringWriteCannotCommitOrReuseSession() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            val session = manager.open()
            val problem = failure {
                manager.write(session) { db ->
                    db.execSQL("UPDATE ledger_metadata SET revision=1")
                    session.guard.revoke(LedgerProblem.CORRUPT)
                }
            }
            assertEquals(LedgerProblem.CORRUPT, problem)
            assertEquals(problem, failure { manager.write(session) { error("invalid") } })
            manager.close()
            manager.write(manager.open()) { db ->
                assertEquals(0L, db.scalar("SELECT revision FROM ledger_metadata"))
            }
        } finally {
            manager.close()
        }
    }

    @Test
    fun missingOldDatabaseNeverReappears() = runBlocking {
        val manager = LedgerSessionManager(context, store())
        try {
            manager.open()
            manager.close()
            assertTrue(store().database.renameTo(File(temp.root, "preserved.db")))
            assertEquals(LedgerProblem.INCOMPLETE, failure { manager.open() })
            assertFalse(store().database.exists())
        } finally {
            manager.close()
        }
    }

    private suspend fun failure(block: suspend () -> Unit): LedgerProblem = try {
        block()
        error("Expected a protected failure")
    } catch (fault: LedgerFault) {
        fault.problem
    }

    private fun SupportSQLiteDatabase.scalar(sql: String) = compileStatement(sql).use {
        it.simpleQueryForLong()
    }
}
