package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy as Policy
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureCatchUpPolicyTest {
    @Test
    fun upgradeStartsNowAndOffResetsAnchor() {
        val config = AutoCaptureConfig(masterEnabled = true, bankSmsEnabled = true)
        val initial = CaptureCatchUpCursor("epoch").configured(config, 100)
        assertEquals(100L, initial.since[CaptureChannel.BANK_SMS])
        val anchored = initial.copy(lastSmsId = 12)
        assertEquals(anchored, anchored.configured(config, 200))
        val off = anchored.configured(config.copy(masterEnabled = false, sourceRevision = 1), 300)
        assertEquals(-1L, off.lastSmsId)
        assertEquals(1L, off.generation)
        assertEquals(400L, off.configured(config, 400).since[CaptureChannel.BANK_SMS])
    }

    @Test
    fun cutoffNeverIncludesDisabledOrOldHistory() {
        assertNull(Policy.cutoffMillis(100, 0))
        assertEquals(90L, Policy.cutoffMillis(100, 90))
        assertEquals(100L, Policy.cutoffMillis(100 + Policy.CATCH_UP_WINDOW_MILLIS, 1))
        assertEquals(40_000L..110_000L, Policy.bodyWindow(100_000))
    }

    @Test
    fun receiptWindowIsEquivalentInBothArrivalOrders() {
        val broadcast = 100000L
        for (delta in listOf(-10001L, -10000L, 0L, 60000L, 60001L)) {
            val inbox = broadcast + delta
            assertEquals(
                broadcast in Policy.bodyWindow(inbox),
                inbox in Policy.inboxWindow(broadcast)
            )
        }
    }

    @Test
    fun carrierPrefixAndPartCountAreNotIdentity() {
        val time = System.currentTimeMillis()
        val body = "支出CNY 7.50，交易对方：财付通"
        val key = Policy.smsEventKey("95588", time, body)
        assertEquals(key, Policy.smsEventKey("+8695588", time, body))
        assertNotEquals(key, Policy.smsEventKey("95588", time + 1, body))
        val parser = CaptureMessageParser(LedgerCalendar(Clock.systemUTC()))
        val sms = RawCaptureSignal(CaptureChannel.BANK_SMS, "95588", "", body, time, key)
        assertEquals(
            requireNotNull(parser.parse(sms)).exactFingerprint,
            parser.parse(sms.copy(sourceKey = "+8695588"))?.exactFingerprint
        )
    }

    @Test
    fun messageIdentityIgnoresNotificationRepost() {
        fun key(id: String, time: Long?) = Policy.notificationSeenHash(
            RawCaptureSignal(CaptureChannel.WECHAT_NOTIFICATION, "pkg", "title", "text", time ?: 0),
            id,
            time != null
        )
        assertEquals(key("a", 10), key("b", 10))
        assertNotEquals(key("a", 10), key("a", 11))
        assertNotEquals(key("a", null), key("b", null))
        assertEquals(64, key("a", null).length)
    }
}
