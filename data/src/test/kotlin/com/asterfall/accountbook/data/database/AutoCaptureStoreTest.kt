package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType
import java.sql.DriverManager
import java.sql.Statement
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutoCaptureStoreTest {
    @Test
    fun v6AddsOnlyLocalDigestAndExplicitWatermarkColumns() {
        val sql = mutableListOf<String>()
        CaptureStoreV6.migrateFromV5 { sql += it }
        assertEquals(7, sql.size)
        assertTrue(sql.first().startsWith("CREATE TABLE capture_seen(signal_hash TEXT PRIMARY KEY"))
        assertTrue(sql.last().startsWith("CREATE TABLE capture_watermark"))
        val columns = listOf(
            "ledger_epoch",
            "config_generation",
            "last_sms_id",
            "sms_toggle_gen",
            "sms_since",
            "wechat_since",
            "alipay_since",
            "bank_app_since",
            "bank_sms_notif_since"
        )
        assertTrue(columns.all { it in sql.last() })
        assertFalse("json" in sql.last())
    }

    private fun Statement.columns(table: String) = executeQuery("PRAGMA table_info($table)").use {
        buildList { while (it.next()) add(it.getString("name")) }
    }

    private fun Statement.createSnapshotTables() {
        execute(
            "CREATE TABLE capture_records(event_id TEXT PRIMARY KEY,state TEXT,captured_at INTEGER)"
        )
        execute(
            "CREATE TABLE capture_fingerprints(event_id TEXT,fingerprint TEXT,captured_at INTEGER)"
        )
    }

    @Test
    fun v5ThroughV8PreservesPendingRowsAndWatermark() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.createSnapshotTables()
                sql.execute("CREATE TABLE capture_meta(id INTEGER PRIMARY KEY)")
                sql.execute("INSERT INTO capture_records VALUES('a','PENDING_UPGRADE',0)")
                CaptureStoreV6.migrateFromV5 { sql.execute(it) }
                val original = sql.columns("capture_watermark")
                assertEquals(5, original.count { it.endsWith("_since") })
                sql.execute("INSERT INTO capture_watermark VALUES(1,'epoch',8,42,3,1,2,3,4,5)")
                CaptureSchema.upgradeFromV4(6) { sql.execute(it) }
                val expected = original + listOf("alipay_a11y_v2_since", "wechat_a11y_since")
                assertEquals(expected, sql.columns("capture_watermark"))
                sql.executeQuery("SELECT * FROM capture_watermark").use {
                    assertTrue(it.next())
                    assertEquals(42L, it.getLong("last_sms_id"))
                    assertEquals(5L, it.getLong("bank_sms_notif_since"))
                    assertEquals(0L, it.getLong("alipay_a11y_v2_since"))
                    assertEquals(0L, it.getLong("wechat_a11y_since"))
                }
                sql.executeQuery("SELECT * FROM capture_records").use {
                    assertTrue(it.next())
                    assertEquals("PENDING_UPGRADE", it.getString("state"))
                    assertEquals(0, it.getInt("is_refund"))
                    assertEquals(null, it.getString("trade_ref_hash"))
                    assertEquals(null, it.getString("trade_ref_kind"))
                    assertEquals(null, it.getString("upgrade_trade_ref_hash"))
                    assertEquals(null, it.getString("upgrade_trade_ref_kind"))
                }
            }
        }
    }

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun v7UpgradeKeepsEveryRetiredSnapshotTokenAndFingerprint() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                CaptureSchema.createV7 { sql.execute(it) }
                for (state in CaptureState.entries) {
                    sql.execute(
                        """INSERT INTO capture_records(event_id,ledger_epoch,channel,state,
                            created_at,edit_token,upgrade_channel,upgrade_event_key,saved_name)
                            VALUES('$state','A','ALIPAY_ACCESSIBILITY_V2','$state',1,'token',
                            'ALIPAY_ACCESSIBILITY_V2','key','saved')"""
                    )
                    sql.execute("INSERT INTO capture_fingerprints VALUES('fp','$state',1)")
                }
                CaptureSchema.upgradeFromV4(7) {
                    assertFalse(it.contains("DELETE", ignoreCase = true))
                    sql.execute(it)
                }
                val rows = sql.executeQuery(
                    """SELECT * FROM capture_records JOIN capture_fingerprints USING(event_id)
                        WHERE channel='ALIPAY_ACCESSIBILITY_V2' AND edit_token='token'
                        AND upgrade_channel=channel AND upgrade_event_key='key'
                        AND saved_name='saved' AND fingerprint='fp'"""
                )
                val states = rows.use { buildSet { while (it.next()) add(it.getString("state")) } }
                assertEquals(CaptureState.entries.map { it.name }.toSet(), states)
            }
        }
    }

    @Test
    fun mixedSnapshotWritesOnlyBillKeyAndPersistsUndoAcrossReopen() {
        val url = "jdbc:sqlite:${temp.newFile().absolutePath}"
        val notice = ParsedCapture(
            TransactionType.EXPENSE, 100, LocalDate.of(2026, 1, 1), "Shop", "shop", true,
            false, ProxyTarget.NONE, CaptureChannel.WECHAT_NOTIFICATION, null, "fp", 100,
            "a".repeat(64)
        )
        val key = "b".repeat(64)
        val provider = BillSyncProvider.WECHAT
        val bill = notice.copy(channel = provider.channel, stableEventKey = key)
        val consumed = Consumption(key, null, 101, billProvider = provider)
        val pending = notice.pendingRecord("A", 100, notice.name, 1)
        val mixed = pending.committed().merged(bill)
        DriverManager.getConnection(url).use { db ->
            val sql = db.createStatement()
            CaptureSchema.create { sql.execute(it) }
            fun execute(statement: String, args: Array<Any>) {
                db.prepareStatement(statement).use { query ->
                    args.forEachIndexed { i, arg -> query.setObject(i + 1, arg) }
                    query.executeUpdate()
                }
            }
            pending.saveBillKeys(consumed, ::execute)
            assertFalse(sql.executeQuery("SELECT * FROM bill_sync_tombstones").next())
            mixed.saveBillKeys(consumed, ::execute)
            sql.executeQuery("SELECT * FROM bill_sync_tombstones").use {
                assertTrue(it.next())
                assertEquals(key, it.getString("event_key"))
                assertEquals("COMMITTED", it.getString("state"))
                assertFalse(it.next())
            }
            mixed.copy(state = CaptureState.UNDONE).saveBillKeys(null, ::execute)
        }
        DriverManager.getConnection(url).use { db ->
            db.createStatement().executeQuery("SELECT * FROM bill_sync_tombstones").use {
                assertTrue(it.next())
                assertEquals(key, it.getString("event_key"))
                assertEquals("UNDONE", it.getString("state"))
                assertEquals("WECHAT", it.getString("provider"))
                assertEquals(101L, it.getLong("created_at"))
                assertFalse(it.next())
            }
        }
    }

    @Test
    fun freshV8RetainsMixedBillsFor45DaysAndTombstonesUntilReplacement() {
        val day = 86_400_000L
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            val sql = db.createStatement()
            CaptureSchema.create { sql.execute(it) }
            assertTrue("wechat_a11y_since" in sql.columns("capture_watermark"))
            sql.execute("INSERT INTO bill_sync_state VALUES('WECHAT','A',1,2,'head')")
            sql.execute("INSERT INTO bill_sync_tombstones VALUES('one','A','WECHAT','UNDONE',0)")
            sql.execute("INSERT INTO bill_sync_tombstones VALUES('two','A','ALIPAY','COMMITTED',0)")
            fun insert(id: String, channel: String, merged: String, created: Long) {
                sql.execute(
                    """INSERT INTO capture_records(event_id,ledger_epoch,channel,state,created_at,
                        captured_at,merged_channels,edit_token) VALUES('$id','A','$channel',
                        'COMMITTED',$created,0,'$merged','token')"""
                )
            }
            insert("sync", "ALIPAY_BILL_SYNC", "", day)
            insert("mixed", "BANK_SMS", "BANK_SMS,WECHAT_BILL_SYNC", 0)
            insert("live", "BANK_SMS", "BANK_SMS", 0)
            fun prune(epoch: String, now: Long): Set<String> {
                CaptureStoreV6.prune(epoch, now) { table, where, args ->
                    db.prepareStatement("DELETE FROM $table WHERE $where").use { query ->
                        args.forEachIndexed { i, value -> query.setString(i + 1, value) }
                        query.executeUpdate()
                    }
                }
                return sql.executeQuery("SELECT event_id FROM capture_records").use {
                    buildSet { while (it.next()) add(it.getString(1)) }
                }
            }
            assertEquals(3, prune("A", 7 * day).size)
            assertEquals(setOf("sync", "mixed"), prune("A", 7 * day + 1))
            assertEquals(setOf("sync", "mixed"), prune("A", 45 * day))
            assertEquals(setOf("sync"), prune("A", 45 * day + 1))
            assertTrue(prune("A", 365 * day).isEmpty())
            fun count(table: String) = sql.executeQuery("SELECT count(*) FROM $table").use {
                check(it.next())
                it.getInt(1)
            }
            assertEquals(2, count("bill_sync_tombstones"))
            assertEquals(1, count("bill_sync_state"))
            prune("B", 365 * day)
            assertEquals(0, count("bill_sync_tombstones"))
            assertEquals(0, count("bill_sync_state"))
        }
    }

    @Test
    fun v6ThroughV8ReopensMultipleSnapshotAndPendingReferencesAndLegacySingleValues() {
        val url = "jdbc:sqlite:${temp.newFile().absolutePath}"
        val order = TradeRefDigest(TradeRefKind.ORDER_NO, "a".repeat(64))
        val bank = TradeRefDigest(TradeRefKind.TRADE_NO, "b".repeat(64))
        val refund = TradeRefDigest(TradeRefKind.REFUND_NO, "c".repeat(64))
        val saved = setOf(order, bank)
        val pending = setOf(bank, refund)
        DriverManager.getConnection(url).use { db ->
            db.createStatement().use { sql ->
                sql.createSnapshotTables()
                sql.execute("CREATE TABLE capture_watermark(id INTEGER PRIMARY KEY)")
                CaptureStoreV7.migrateFromV6 { sql.execute(it) }
            }
            val insert = "INSERT INTO capture_records(event_id,trade_ref_hash," +
                "upgrade_trade_ref_hash,is_refund) VALUES('event',?,?,1)"
            db.prepareStatement(insert).use {
                it.setString(1, StoredTradeRefs.encode(saved))
                it.setString(2, StoredTradeRefs.encode(pending))
                it.executeUpdate()
            }
        }
        DriverManager.getConnection(url).use { db ->
            db.createStatement().use { sql ->
                CaptureStoreV8.migrateFromV7 { sql.execute(it) }
                sql.executeQuery("SELECT * FROM capture_records").use { row ->
                    assertTrue(row.next())
                    fun read(prefix: String) = StoredTradeRefs.decode(
                        row.getString("${prefix}trade_ref_hash"),
                        row.getString("${prefix}trade_ref_kind")
                    )
                    assertEquals(saved, read(""))
                    assertEquals(pending, read("upgrade_"))
                    assertEquals(1, row.getInt("is_refund"))
                }
            }
        }
        assertEquals(setOf(order), StoredTradeRefs.decode(order.sha256, order.kind.name))
    }

    @Test
    fun replacementClearsProgressWhileAppendOnlyRekeysRows() {
        val clear = mutableListOf<String>()
        val advance = mutableListOf<String>()
        CaptureStoreV6.clear { clear += it }
        CaptureStoreV6.advance { advance += it }
        val tables = listOf(
            "capture_records",
            "capture_seen",
            "capture_watermark",
            "capture_sms_claims",
            "bill_sync_state",
            "bill_sync_tombstones"
        )
        for (table in tables) {
            assertTrue("DELETE FROM $table" in clear)
            assertTrue("UPDATE $table SET ledger_epoch=? WHERE ledger_epoch=?" in advance)
        }
        assertEquals(6, advance.size)
        assertEquals("UPDATE capture_meta SET pending_clear=0 WHERE id=1", clear.last())
    }

    @Test
    fun v4ToV5OnlyAddsNullableColumnsWithoutReplacingRecordsOrFingerprints() {
        val statements = mutableListOf<String>()
        CaptureStoreV5.migrateFromV4 { statements += it }
        val prefix = "ALTER TABLE capture_records ADD COLUMN "
        val columns = listOf(
            "sender_key TEXT", "upgrade_name TEXT", "upgrade_category_id INTEGER",
            "upgrade_updated_at INTEGER", "upgrade_normalized_source TEXT", "upgrade_channel TEXT",
            "upgrade_bank_code TEXT", "upgrade_sender_key TEXT", "upgrade_event_key TEXT",
            "upgrade_fingerprint TEXT", "upgrade_captured_at INTEGER"
        )
        assertEquals(columns.map { prefix + it }, statements)
        val sms = CaptureChannel.BANK_SMS_NOTIFICATION
        assertEquals(sms, StoredChannels.parse(sms.name))
        assertEquals(
            setOf(CaptureChannel.BANK_SMS, sms),
            StoredChannels.merged("BANK_SMS,$sms", sms)
        )
    }

    @Test
    fun legacyChannelsAreSkippedWithoutLosingValidMergedSources() {
        val sms = CaptureChannel.BANK_SMS
        val app = CaptureChannel.BANK_APP_NOTIFICATION
        for (old in listOf("WECHAT_ACCESSIBILITY", "ALIPAY_ACCESSIBILITY", "UNKNOWN")) {
            assertEquals(null, StoredChannels.parse(old))
            assertEquals(setOf(sms, app), StoredChannels.merged("$sms,$old,$app", sms))
            assertEquals(setOf(sms), StoredChannels.merged(old, sms))
        }
        assertEquals(setOf(sms), StoredChannels.merged("", sms))
    }

    @Test
    fun retiredPrimaryKeepsFirstValidMergedChannelOnUpgrade() {
        val sms = CaptureChannel.BANK_SMS
        val notification = CaptureChannel.WECHAT_NOTIFICATION
        for (old in listOf("WECHAT_ACCESSIBILITY", "ALIPAY_ACCESSIBILITY")) {
            assertEquals(sms, StoredChannels.primary(old, "$old,UNKNOWN,$sms,$notification"))
            assertEquals(notification, StoredChannels.primary(old, "$notification,$sms"))
            assertEquals(null, StoredChannels.primary(old, "$old,UNKNOWN"))
        }
    }

    @Test
    fun wideCandidateQueryKeepsRealtimeFingerprintsAtOneMinute() {
        val at = 100000L
        assertEquals(-20000L..220000L, captureWindow(at))
        for (channel in listOf(CaptureChannel.WECHAT_BILL_SYNC, CaptureChannel.ALIPAY_BILL_SYNC)) {
            assertTrue(fingerprintActive(0, 120_000, channel = channel))
            assertTrue(fingerprintActive(120_000, 0, channel = channel))
            assertFalse(fingerprintActive(0, 120_001, channel = channel))
        }
        for (time in listOf(40000L, at, 160000L)) {
            assertTrue(fingerprintActive(time, at))
        }
        assertFalse(fingerprintActive(39999, at))
        assertFalse(fingerprintActive(160001, at))
    }

    @Test
    fun undoDoesNotShiftFingerprintWindowAwayFromDelivery() {
        assertTrue(fingerprintActive(0, 60_000))
        assertFalse(fingerprintActive(0, 120_000))
        assertTrue(fingerprintActive(110_000, 120_000))
        assertFalse(fingerprintActive(110_000, 120_000, undoneEventAt = 0))
        assertFalse(fingerprintActive(110_000, 120_000, undoneEventAt = 0, sameEvent = true))
        assertFalse(fingerprintActive(60_000, 65_000, undoneEventAt = 0))
        assertTrue(fingerprintActive(60_000, 65_000, undoneEventAt = 0, sameEvent = true))
        assertTrue(fingerprintActive(110_000, 60_000, undoneEventAt = 0))
        assertEquals(1L, captureCutoff(604800001L))
    }
}
