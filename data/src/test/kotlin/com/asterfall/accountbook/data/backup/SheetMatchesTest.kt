package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SheetMatchesTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val fixture = SheetFixture(temp)

    @Test
    fun reservesExactNamesBeforeConsumingRemainingAmountsAndOnlyQueriesValidRange() {
        val file = temp.newFile().apply {
            writeText(
                "日期,金额,名称\ninvalid,-1,F\n2025-01-01,-1,A\n2025-01-01,-1,B\n" +
                    "2025-01-01,-1,C\n2025-01-02,-1,D\n2025-01-01,1,E"
            )
        }
        val sheet = fixture.parse(file) { start, end ->
            assertEquals("2025-01-01", start)
            assertEquals("2025-01-02", end)
            SheetMatches().apply {
                add(start, TransactionType.EXPENSE, 100, "c")
                add(start, TransactionType.EXPENSE, 100, "other")
            }
        }
        assertEquals(listOf("B", "D", "E"), sheet.entries().map { it.name })
        assertEquals(2L, sheet.preview.duplicateCount)
        assertEquals(1L, sheet.preview.skippedCount)
        assertEquals(200L, sheet.preview.dedup.expenseTotalFen)
        assertEquals(400L, sheet.preview.full.expenseTotalFen)
        assertTrue(sheet.preview.canImportFull)
        val names = mutableListOf<String>()
        sheet.rows(false) { index, row -> names.add(index, row.name) }
        assertEquals(listOf("A", "B", "C", "D", "E"), names)
    }

    @Test
    fun fullLimitDoesNotBlockDedupAndAllDuplicatesCannotCommitByDefault() {
        val file = temp.newFile().apply { writeText("日期,金额,名称\n2025-01-01,-1,A") }
        val snapshot = fixture.snapshot.copy(transactionBytes = MAX_TRANSACTIONS_BYTES)
        val sheet = fixture.parse(file, snapshot) { start, _ ->
            SheetMatches().apply { add(start, TransactionType.EXPENSE, 100, "a") }
        }
        assertFalse(sheet.preview.canImportFull)
        assertEquals(0L, sheet.dedupBytes)
        assertTrue(sheet.fullBytes > 0)
        assertFalse(sheet.preview.dedup.willCreateUndefinedExpense)
        assertTrue(sheet.preview.full.willCreateUndefinedExpense)
        assertThrows(Rejected::class.java) { sheet.checkPreview(sheet.preview) }
        assertThrows(BackupLimit::class.java) { sheet.checkPreview(sheet.preview, false) }
    }

    @Test
    fun onlyDedupFitsRowBudget() {
        val file = temp.newFile().apply { writeText("日期,金额,名称\n2025-01-01,-1,A\n2025-01-01,-1,A") }
        val book = fixture.snapshot
        val snapshot = book.copy(counts = book.counts.copy(expense = MAX_ROWS - 1L))
        val sheet = fixture.parse(file, snapshot) { start, _ ->
            SheetMatches().apply { add(start, TransactionType.EXPENSE, 100, "a") }
        }
        assertFalse(sheet.preview.canImportFull)
        sheet.checkPreview(sheet.preview)
        assertEquals(1L, sheet.preview.dedup.validCount)
        assertThrows(BackupLimit::class.java) { sheet.validate(snapshot.counts, 0, false) }
    }

    @Test
    fun changedLedgerOrRevisionInvalidatesPreview() {
        val version = fixture.snapshot.version
        version.requireVersion("ledger", 1)
        for (changed in listOf(version.copy(id = "other"), version.copy(revision = 2))) {
            val error = assertThrows(Rejected::class.java) { changed.requireVersion("ledger", 1) }
            assertEquals(AppError.LEDGER_CHANGED, error.error)
        }
    }
}
