package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.RecoveryCommit
import com.asterfall.accountbook.data.backup.sheetResult
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerSwitch
import com.asterfall.accountbook.data.storage.OpenPlan
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.repository.SpreadsheetImportOutcome
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CaptureTransitionsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun Connection.execute(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun Connection.seed() {
        CaptureSchema.create { execute(it) }
        execute(
            "INSERT INTO capture_records(event_id,ledger_epoch,captured_at,state,created_at," +
                "edit_token) VALUES('r','A',1,'COMMITTED',1,'token')"
        )
        execute("INSERT INTO capture_fingerprints VALUES('fingerprint','r',1)")
        execute("INSERT INTO bill_sync_state VALUES('WECHAT','A',1,2,'head')")
        execute("INSERT INTO bill_sync_tombstones VALUES('bill','A','WECHAT','UNDONE',1)")
        execute("INSERT INTO capture_seen VALUES('hash','A',1,'EVENT')")
        execute(
            "INSERT INTO capture_watermark(id,ledger_epoch,config_generation,last_sms_id) " +
                "VALUES(1,'A',1,42)"
        )
        execute("INSERT INTO capture_sms_claims VALUES('one','A','digest',1,'BROADCAST',0,1,'a')")
    }

    private fun Connection.prune(epoch: String, now: Long = 100) {
        CaptureTransitions(temp.root).replay(epoch) { chain, replacedAt ->
            autoCommit = false
            try {
                if (replacedAt != null) {
                    CaptureStoreV6.clear { execute(it) }
                    execute("UPDATE capture_meta SET replaced_at=$replacedAt WHERE id=1")
                }
                for ((previous, next) in chain) {
                    CaptureStoreV6.advance { sql ->
                        prepareStatement(sql).use {
                            it.setString(1, next)
                            it.setString(2, previous)
                            it.executeUpdate()
                        }
                    }
                }
                commit()
            } finally {
                rollback()
                autoCommit = true
            }
        }
        CaptureStoreV6.prune(epoch, now) { table, where, args ->
            prepareStatement("DELETE FROM $table WHERE $where").use { statement ->
                args.forEachIndexed { index, value -> statement.setString(index + 1, value) }
                statement.executeUpdate()
            }
        }
    }

    private fun Connection.count(where: String): Int = createStatement().use { statement ->
        statement.executeQuery("SELECT count(*) FROM $where").use {
            check(it.next())
            it.getInt(1)
        }
    }

    private val log get() = File(temp.root, "capture_epoch_transitions.log")

    @Test
    fun existingAfterSwitchReplaysBeforePruneAndSupersedesOldJournal() {
        val id = UUID.randomUUID().toString()
        val plan = OpenPlan.Switching(id, "restore-$id.db")
        val store = ActiveLedgerStore(
            File(temp.root, "db/ledger.db"),
            temp.newFolder("records"),
            temp.newFolder("local")
        )
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.staged.writeText(id)
        change.preserveAndMark()
        val transitions = CaptureTransitions(temp.root)
        transitions.prepare("A", "B")
        val before = System.currentTimeMillis()
        change.finish(transitions::pendingReplacement) { assertEquals(id, it.readText()) }
        val after = System.currentTimeMillis()
        // 模拟 complete 后未执行即时重放即退出，新实例已不再进入 Switching。
        assertEquals(OpenPlan.Existing(id, false), store.inspect())
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            db.prune("$id|")
            assertEquals(0, db.count("capture_records"))
            assertEquals(0, db.count("bill_sync_state"))
            assertEquals(0, db.count("bill_sync_tombstones"))
            assertEquals(0, db.count("capture_seen"))
            assertEquals(0, db.count("capture_sms_claims"))
            assertEquals(0, db.count("capture_watermark"))
            assertEquals(false, log.exists())
            val boundary = db.createStatement().use { statement ->
                statement.executeQuery("SELECT replaced_at FROM capture_meta").use {
                    check(it.next())
                    it.getLong(1)
                }
            }
            assertEquals(true, boundary in before..after)
            val source = CaptureChannel.WECHAT_NOTIFICATION
            val enabled = AutoCaptureConfig(
                masterEnabled = true,
                notificationListenerEnabled = true,
                wechatNotificationEnabled = true,
                sourceSince = mapOf(source to before - 1000)
            )
            val cursor = CaptureCatchUpCursor("$id|").configured(enabled, after + 1000, boundary)
            assertEquals(boundary, cursor.since[source])
        }
    }

    @Test
    fun unpublishedTargetCannotClearActiveLedgerOrSuppressItsTransition() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            val transitions = CaptureTransitions(temp.root)
            transitions.prepare("A", "B")
            transitions.pendingReplacement("new")
            db.prune("B")
            assertEquals(1, db.count("capture_watermark WHERE last_sms_id=42"))
            assertEquals(1, db.count("capture_meta WHERE replaced_at=0"))
            assertEquals(1, db.count("bill_sync_state WHERE ledger_epoch='B'"))
            assertEquals(1, db.count("bill_sync_tombstones WHERE ledger_epoch='B'"))
            db.prune("new|")
            assertEquals(1, db.count("capture_meta WHERE replaced_at>0"))
        }
    }

    @Test
    fun committedReplacementKeepsOnlyNewRecoveryAndBlocksReadsUntilCleanupSucceeds() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            val previous = temp.newFile("old")
            val next = temp.newFile("new")
            db.execute(
                "CREATE TRIGGER fail BEFORE DELETE ON capture_sms_claims " +
                    "BEGIN SELECT RAISE(ABORT,'cleanup failed'); END"
            )
            val recovery = RecoveryCommit()
            CaptureTransitions(temp.root).prepare("A", "B", 1234)
            try {
                recovery.confirm { db.prune("B") }
            } finally {
                File(recovery.obsolete(previous.path, next.path)).delete()
            }
            assertEquals(true, recovery.committed)
            assertEquals(true, next.exists())
            assertEquals(false, previous.exists())
            assertEquals(true, log.exists())
            assertThrows(SQLException::class.java) { db.prune("B") }
            assertEquals(1, db.count("capture_records"))
            db.execute("DROP TRIGGER fail")
            db.prune("B")
            assertEquals(1, db.count("capture_meta WHERE replaced_at=1234"))
            assertEquals(0, db.count("capture_watermark"))
            assertEquals(0, db.count("capture_sms_claims"))
            assertEquals(false, log.exists())
        }
    }

    @Test
    fun rollbackDoesNotClearAndSubsequentAppendRetainsPendingReplacement() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            CaptureTransitions(temp.root).prepare("A", "B", 1234)
            db.prune("A")
            assertEquals(1, db.count("capture_watermark"))
            assertEquals("new", RecoveryCommit().obsolete("old", "new"))
            CaptureTransitions(temp.root).prepare("A", "C", 2345)
            CaptureTransitions(temp.root).prepare("C", "D")
            db.prune("D")
            assertEquals(1, db.count("capture_meta WHERE replaced_at=2345"))
            assertEquals(0, db.count("capture_records"))
        }
    }

    @Test
    fun failedMigrationBlocksPruneAndReplaysAcrossRestartAndAppend() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            db.execute(
                "CREATE TRIGGER fail BEFORE UPDATE ON capture_sms_claims " +
                    "BEGIN SELECT RAISE(ABORT,'failed write'); END"
            )
            CaptureTransitions(temp.root).prepare("A", "B")
            val recovery = RecoveryCommit()
            val outcome = SpreadsheetImportOutcome(0, 1)
            val result = runBlocking {
                sheetResult {
                    recovery.confirm { db.prune("B") }
                    outcome
                }
            }
            assertEquals(AppResult.Success(outcome), result)
            assertEquals(true, recovery.committed)
            assertEquals(true, log.exists())
            assertThrows(SQLException::class.java) { db.prune("B") }
            assertEquals(1, db.count("capture_watermark WHERE ledger_epoch='A' AND last_sms_id=42"))
            db.execute("DROP TRIGGER fail")
            db.prune("B")
            for (table in listOf("records", "seen", "watermark", "sms_claims")) {
                assertEquals(1, db.count("capture_$table WHERE ledger_epoch='B'"))
            }
            assertEquals(1, db.count("capture_fingerprints"))
            CaptureTransitions(temp.root).prepare("B", "C")
            CaptureTransitions(temp.root).prepare("C", "D")
            db.prune("D")
            assertEquals(1, db.count("capture_watermark WHERE ledger_epoch='D' AND last_sms_id=42"))
            CaptureTransitions(temp.root).prepare("D", "rolledBack")
            db.prune("D")
            assertEquals(1, db.count("capture_seen WHERE ledger_epoch='D'"))
        }
    }

    @Test
    fun exactInboxSettlesOnlyItsBroadcast() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            db.execute(
                "INSERT INTO capture_sms_claims VALUES('two','A','digest',2,'BROADCAST',0,1,'b')"
            )
            db.prepareStatement(CaptureStoreV6.SETTLE).use {
                it.setString(1, "A")
                it.setString(2, "a")
                assertEquals(1, it.executeUpdate())
                assertEquals(0, it.executeUpdate())
            }
            assertEquals(1, db.count("capture_sms_claims WHERE signal_hash='b' AND paired=0"))
        }
    }

    @Test
    fun sqliteClaimsPairEarliestOnceAndRetainForFortyEightHours() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.seed()
            db.execute(
                "INSERT INTO capture_sms_claims VALUES('two','A','digest',30001,'BROADCAST',0,1,'b')"
            )
            val expiry = 1 + CaptureCatchUpPolicy.SEEN_RETENTION_MILLIS
            db.prune("A", expiry)
            db.prepareStatement(CaptureStoreV6.PAIR).use {
                it.setString(1, "A")
                it.setString(2, "digest")
                it.setString(3, "INBOX")
                it.setLong(4, 1)
                it.setLong(5, 70001)
                assertEquals(1, it.executeUpdate())
                assertEquals(1, db.count("capture_sms_claims WHERE claim_id='one' AND paired=1"))
                assertEquals(1, it.executeUpdate())
                assertEquals(0, it.executeUpdate())
            }
            db.prune("A", expiry + 1)
            assertEquals(0, db.count("capture_sms_claims"))
        }
    }
}
