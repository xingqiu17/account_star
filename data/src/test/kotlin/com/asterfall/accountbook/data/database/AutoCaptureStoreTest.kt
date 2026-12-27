package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.TradeRefKind
import java.sql.DriverManager
import java.sql.Statement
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
    fun v5ThroughV7PreservesPendingRowsAndWatermarkWithExactlyOneNewSource() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.createSnapshotTables()
                sql.execute("CREATE TABLE capture_meta(id INTEGER PRIMARY KEY)")
                sql.execute("INSERT INTO capture_records VALUES('a','PENDING_UPGRADE',0)")
                CaptureStoreV6.migrateFromV5 { sql.execute(it) }
                val original = sql.columns("capture_watermark")
                assertEquals(5, original.count { it.endsWith("_since") })
                sql.execute("INSERT INTO capture_watermark VALUES(1,'epoch',8,42,3,1,2,3,4,5)")
                CaptureStoreV7.migrateFromV6 { sql.execute(it) }
                assertEquals(original + "alipay_a11y_v2_since", sql.columns("capture_watermark"))
                sql.executeQuery("SELECT * FROM capture_watermark").use {
                    assertTrue(it.next())
                    assertEquals(42L, it.getLong("last_sms_id"))
                    assertEquals(5L, it.getLong("bank_sms_notif_since"))
                    assertEquals(0L, it.getLong("alipay_a11y_v2_since"))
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
    fun v7ReopensMultipleSnapshotAndPendingReferencesAndLegacySingleValues() {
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
        for (table in listOf("capture_records", "capture_seen", "capture_watermark")) {
            assertTrue("DELETE FROM $table" in clear)
            assertTrue("UPDATE $table SET ledger_epoch=? WHERE ledger_epoch=?" in advance)
        }
        assertTrue("DELETE FROM capture_sms_claims" in clear)
        assertEquals(4, advance.size)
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
    fun fingerprintAndCandidateWindowsIncludeBothMinuteBoundaries() {
        val at = 100000L
        assertEquals(40000L..160000L, captureWindow(at))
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
