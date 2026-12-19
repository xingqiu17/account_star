package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.CopyStatus
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionTest {
    @Test
    fun firstRevisionAndCoalescingDeadline() {
        val initial = CopyStatus(ledgerId = "book")
        assertFalse(initial.covers("book", 0))
        assertTrue(initial.copy(syncedRevision = 0).covers("book", 0))
        assertFalse(initial.copy(syncedRevision = 42).covers("book", 43))
        assertFalse(initial.copy(syncedRevision = 42).covers("other", 42))
        assertEquals(5000L, BackupNames.due(1000, 2000))
        assertEquals(16000L, BackupNames.due(1000, 15000))
    }

    @Test
    fun beijingTimeAndUniqueSuffixes() {
        val info = BackupInfo(Instant.parse("2026-12-31T16:00:00Z"), 0, BookCounts(0, 0, 39))
        assertEquals("账本备份_20270101_000000.accountbook", BackupNames.manual(info.exportedAt))
        val base = "记账星自动副本_20270101_000000_r0"
        val existing = setOf("$base.accountbook", "${base}_1.accountbook")
        assertEquals("${base}_2.accountbook", BackupNames.automatic(info, existing))
    }
}
