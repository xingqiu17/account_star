package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.CaptureChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureStoreTest {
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
