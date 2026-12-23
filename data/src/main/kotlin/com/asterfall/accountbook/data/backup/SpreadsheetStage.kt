package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.repository.SpreadsheetRowIssue
import com.asterfall.accountbook.domain.repository.SpreadsheetSummary
import com.asterfall.accountbook.domain.result.AppError
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

private const val SAMPLE_LIMIT = 5

internal data class SheetSnapshot(
    val version: BookVersion,
    val categories: CategoryIndex,
    val counts: BookCounts,
    val transactionBytes: Long
)

private fun SpreadsheetSummary.fits(counts: BookCounts, bytes: Long): Boolean {
    val missing = listOf(willCreateUndefinedIncome, willCreateUndefinedExpense).count { it }
    return counts.income + counts.expense + validCount <= MAX_ROWS &&
        counts.categories + missing <= MAX_CATEGORIES && bytes <= MAX_TRANSACTIONS_BYTES
}

internal data class FrozenSheet(
    val file: File,
    val preview: SpreadsheetPreview,
    val dedupBytes: Long,
    val fullBytes: Long
) {
    fun validate(counts: BookCounts, transactionBytes: Long, skipDuplicates: Boolean = true) {
        val added = if (skipDuplicates) dedupBytes else fullBytes
        bounded(preview.summary(skipDuplicates).fits(counts, transactionBytes + added))
    }

    fun checkPreview(request: SpreadsheetPreview, skipDuplicates: Boolean = true) {
        if (request != preview || preview.summary(skipDuplicates).validCount == 0L) {
            throw Rejected(AppError.INVALID_SPREADSHEET)
        }
        bounded(skipDuplicates || preview.canImportFull)
    }

    fun rows(skipDuplicates: Boolean = true, accept: (Int, SheetEntry) -> Unit) {
        var index = 0
        file.entries(preview.full.validCount) { _, row, isDuplicate ->
            if (!skipDuplicates || !isDuplicate) accept(index++, row)
        }
        check(index.toLong() == preview.summary(skipDuplicates).validCount)
    }
}

internal fun File.entries(count: Long, accept: (Int, SheetEntry, Boolean) -> Unit) {
    DataInputStream(inputStream().buffered()).use { input ->
        repeat(count.toInt()) { index ->
            val type = if (input.readBoolean()) TransactionType.INCOME else TransactionType.EXPENSE
            val row =
                SheetEntry(
                    type,
                    input.readLong(),
                    input.readUTF(),
                    input.readLong(),
                    input.readUTF()
                )
            accept(index, row, input.readBoolean())
        }
        check(input.read() == -1)
    }
}

internal fun DataOutputStream.entry(row: SheetEntry, flag: Boolean) {
    writeBoolean(row.type == TransactionType.INCOME)
    writeLong(row.categoryId)
    writeUTF(row.name)
    writeLong(row.amount)
    writeUTF(row.date)
    writeBoolean(flag)
}

private class Totals {
    var count = 0L
    var total = 0L
    var undefined = 0L
    var create = false

    fun record(entry: SheetEntry, fallback: Boolean) {
        count++
        total = Math.addExact(total, entry.amount)
        if (fallback) undefined++
        if (entry.categoryId == 0L) create = true
    }
}

private class SheetTotals {
    private val income = Totals()
    private val expense = Totals()
    var bytes = 0L

    fun record(entry: SheetEntry, fallback: Boolean, size: Long) {
        val totals = if (entry.type == TransactionType.INCOME) income else expense
        totals.record(entry, fallback)
        bytes += size
    }

    fun summary() = SpreadsheetSummary(
        income.count,
        expense.count,
        income.total,
        expense.total,
        income.undefined,
        expense.undefined,
        income.create,
        expense.create
    )
}

internal class SpreadsheetStage(private val output: DataOutputStream, private val now: Long) {
    private val full = SheetTotals()
    private val dedup = SheetTotals()
    private val samples = mutableListOf<SpreadsheetRowIssue>()
    private var skipped = 0L
    var count = 0L
        private set
    var minDate = ""
        private set
    var maxDate = ""
        private set

    fun skip(number: Int, reason: SpreadsheetIssueReason) {
        skipped++
        if (samples.size < SAMPLE_LIMIT) samples += SpreadsheetRowIssue(number, reason)
    }

    fun add(entry: SheetEntry, fallback: Boolean) {
        bounded(count < MAX_ROWS)
        if (count++ == 0L || entry.date < minDate) minDate = entry.date
        maxDate = maxOf(maxDate, entry.date)
        output.entry(entry, fallback)
    }

    fun record(entry: SheetEntry, fallback: Boolean, isDuplicate: Boolean) {
        // 自增 ID 尚未确定，按最大位数及每条一个分隔符保守估算。
        val category = entry.categoryId.takeIf { it > 0 } ?: MAX_RECORD_ID
        val row = TransactionEntity(
            MAX_RECORD_ID,
            category,
            entry.name,
            "",
            entry.amount,
            entry.date,
            now,
            now
        )
        val size = row.backupJson().toByteArray().size + 1L
        full.record(entry, fallback, size)
        if (!isDuplicate) dedup.record(entry, fallback, size)
    }

    fun freeze(file: File, name: String, token: String, snapshot: SheetSnapshot): FrozenSheet {
        val all = full.summary()
        val unique = dedup.summary()
        val preview = SpreadsheetPreview(
            token, name, snapshot.version.id, snapshot.version.revision,
            unique, all, all.validCount - unique.validCount,
            all.fits(snapshot.counts, snapshot.transactionBytes + full.bytes),
            skipped, samples.toList()
        )
        return FrozenSheet(file, preview, dedup.bytes, full.bytes).also {
            it.validate(snapshot.counts, snapshot.transactionBytes)
        }
    }
}
