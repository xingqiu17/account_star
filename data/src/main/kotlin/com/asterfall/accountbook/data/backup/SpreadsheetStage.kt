package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.repository.SpreadsheetRowIssue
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

internal data class FrozenSheet(
    val file: File,
    val preview: SpreadsheetPreview,
    val addedBytes: Long
) {
    fun validate(counts: BookCounts, transactionBytes: Long) {
        val missing = listOf(
            preview.willCreateUndefinedIncome,
            preview.willCreateUndefinedExpense
        ).count {
            it
        }
        bounded(counts.income + counts.expense + preview.validCount <= MAX_ROWS)
        bounded(counts.categories + missing <= MAX_CATEGORIES)
        bounded(transactionBytes + addedBytes <= MAX_TRANSACTIONS_BYTES)
    }

    fun checkPreview(request: SpreadsheetPreview) {
        if (request != preview || preview.validCount == 0L) {
            throw Rejected(AppError.INVALID_SPREADSHEET)
        }
    }

    fun rows(accept: (Int, SheetEntry) -> Unit) {
        DataInputStream(file.inputStream().buffered()).use { input ->
            repeat(preview.validCount.toInt()) { index ->
                val incoming = input.readBoolean()
                val type = if (incoming) TransactionType.INCOME else TransactionType.EXPENSE
                val row = SheetEntry(
                    type,
                    input.readLong(),
                    input.readUTF(),
                    input.readLong(),
                    input.readUTF()
                )
                accept(index, row)
            }
            check(input.read() == -1)
        }
    }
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

internal class SpreadsheetStage(private val output: DataOutputStream, private val now: Long) {
    private val income = Totals()
    private val expense = Totals()
    private val samples = mutableListOf<SpreadsheetRowIssue>()
    private var skipped = 0L
    private var bytes = 0L

    fun skip(number: Int, reason: SpreadsheetIssueReason) {
        skipped++
        if (samples.size < SAMPLE_LIMIT) samples += SpreadsheetRowIssue(number, reason)
    }

    fun add(entry: SheetEntry, fallback: Boolean) {
        bounded(income.count + expense.count < MAX_ROWS)
        val incoming = entry.type == TransactionType.INCOME
        (if (incoming) income else expense).record(entry, fallback)
        // 自增 ID 尚未确定，按最大位数及每条一个分隔符保守估算。
        val category = entry.categoryId.takeIf { it > 0 } ?: MAX_RECORD_ID
        val row =
            TransactionEntity(
                MAX_RECORD_ID,
                category,
                entry.name,
                "",
                entry.amount,
                entry.date,
                now,
                now
            )
        bytes += row.backupJson().toByteArray().size + 1L
        bounded(bytes <= MAX_TRANSACTIONS_BYTES)
        output.writeBoolean(incoming)
        output.writeLong(entry.categoryId)
        output.writeUTF(entry.name)
        output.writeLong(entry.amount)
        output.writeUTF(entry.date)
    }

    fun freeze(file: File, name: String, token: String, snapshot: SheetSnapshot): FrozenSheet {
        val preview = SpreadsheetPreview(
            token,
            name,
            snapshot.version.id,
            snapshot.version.revision,
            income.count,
            expense.count,
            income.total,
            expense.total,
            income.undefined,
            expense.undefined,
            income.create,
            expense.create,
            skipped,
            samples.toList()
        )
        return FrozenSheet(file, preview, bytes).also {
            it.validate(snapshot.counts, snapshot.transactionBytes)
        }
    }
}
