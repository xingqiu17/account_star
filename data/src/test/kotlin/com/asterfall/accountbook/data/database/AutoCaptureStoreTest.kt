package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.CaptureChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
            assertTrue(fingerprintActive(time, false, at, at))
        }
        assertFalse(fingerprintActive(39999, false, at, at))
        assertFalse(fingerprintActive(160001, false, at, at))
    }

    @Test
    fun undoLifetimeStartsAtRemovalEvenWhenTheDeliveryTimestampIsOld() {
        assertTrue(fingerprintActive(100000, true, 1, 160000))
        assertFalse(fingerprintActive(100000, true, 1, 160001))
        assertEquals(1L, captureCutoff(604800001L))
    }
}
