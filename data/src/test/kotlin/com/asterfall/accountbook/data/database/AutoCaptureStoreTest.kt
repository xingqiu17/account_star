package com.asterfall.accountbook.data.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureStoreTest {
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
