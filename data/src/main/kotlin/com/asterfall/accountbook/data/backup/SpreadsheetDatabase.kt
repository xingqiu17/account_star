package com.asterfall.accountbook.data.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.database.LedgerSession
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun SupportSQLiteDatabase.exportSheet(file: File): Long {
    val sql = """SELECT t.transaction_date,c.type,c.name,t.name,t.amount_fen
        FROM transactions t JOIN categories c ON c.id=t.category_id
        ORDER BY t.transaction_date DESC,t.created_at DESC,t.id DESC"""
    val context = currentCoroutineContext()
    return XlsxWriter.write(file) { writer ->
        query(sql).use { rows ->
            while (rows.moveToNext()) {
                context.ensureActive()
                var column = 0
                writer.row(
                    rows.getString(column++),
                    TransactionType.valueOf(rows.getString(column++)),
                    rows.getString(column++),
                    rows.getString(column++),
                    rows.getLong(column)
                )
            }
        }
    }
}

private fun DatabaseSnapshot.transactionBytes(): Long {
    var bytes = 1L
    transactions { bytes += it.backupJson().toByteArray().size + 1L }
    return bytes.coerceAtLeast(2L)
}

internal suspend fun SupportSQLiteDatabase.sheetSnapshot(): SheetSnapshot {
    val source = DatabaseSnapshot(this, currentCoroutineContext())
    val counts = counts()
    bounded(counts.categories <= MAX_CATEGORIES && counts.income + counts.expense <= MAX_ROWS)
    val categories = buildMap {
        source.categories { put(it.type to it.normalizedName, it.id) }
    }
    return SheetSnapshot(versionInfo(), categories, counts, source.transactionBytes())
}

internal suspend fun SupportSQLiteDatabase.sheetMatches(
    expected: BookVersion,
    start: String,
    end: String
): SheetMatches {
    versionInfo().requireVersion(expected.id, expected.revision)
    val context = currentCoroutineContext()
    val matches = SheetMatches()
    val sql = """SELECT t.transaction_date,c.type,t.amount_fen,t.normalized_name
        FROM transactions t JOIN categories c ON c.id=t.category_id
        WHERE t.transaction_date BETWEEN ? AND ?"""
    query(sql, arrayOf(start, end)).use { rows ->
        while (rows.moveToNext()) {
            context.ensureActive()
            var column = 0
            matches.add(
                rows.getString(column++),
                TransactionType.valueOf(rows.getString(column++)),
                rows.getLong(column++),
                rows.getString(column)
            )
        }
    }
    return matches
}

internal fun BookVersion.requireVersion(ledgerId: String, expectedRevision: Long) {
    if (id != ledgerId || revision != expectedRevision) throw Rejected(AppError.LEDGER_CHANGED)
}

internal fun LedgerSession.recheck(sheet: FrozenSheet, context: CoroutineContext, skip: Boolean) {
    val db = connection
    val version = db.versionInfo()
    version.requireVersion(sheet.preview.ledgerId, sheet.preview.revision)
    if (version.revision == Long.MAX_VALUE) throw Rejected(AppError.REVISION_LIMIT)
    val counts = db.counts()
    sheet.validate(counts, 0, skip)
    sheet.validate(counts, DatabaseSnapshot(db, context).transactionBytes(), skip)
}

internal fun LedgerSession.undefined(type: TransactionType): Long = categoryIds.insert(this) { id ->
    val sql = """INSERT INTO categories(id,type,name,normalized_name,icon_key,is_preset,is_enabled)
        VALUES(NULLIF(?,0),?,?,?,?,1,0)"""
    connection.compileStatement(sql).use { stmt ->
        var index = 1
        stmt.bindLong(index++, id)
        stmt.bindString(index++, type.name)
        stmt.bindString(index++, SystemCategories.UNDEFINED_NAME)
        stmt.bindString(index++, SystemCategories.UNDEFINED_NORMALIZED)
        stmt.bindString(index, SystemCategories.UNDEFINED_ICON_KEY)
        stmt.executeInsert()
    }
}

// 临近序列上限时先顺序扫描一次，在写入前确定整批空洞，避免逐笔重扫。
private fun SupportSQLiteDatabase.batchIds(size: Int): LongArray? {
    val seq = query("SELECT seq FROM sqlite_sequence WHERE name='transactions'").use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }
    if (seq <= MAX_RECORD_ID - size) return null
    val result = LongArray(size)
    query("SELECT id FROM transactions ORDER BY id").use { cursor ->
        var candidate = 1L
        var next = 0
        while (next < size && cursor.moveToNext()) {
            val occupied = cursor.getLong(0)
            while (next < size && candidate < occupied) result[next++] = candidate++
            candidate = occupied + 1
        }
        while (next < size) result[next++] = candidate++
    }
    return result
}

internal fun LedgerSession.insertSheet(
    sheet: FrozenSheet,
    base: Long,
    caller: CoroutineContext,
    skip: Boolean
) {
    val preview = sheet.preview.summary(skip)
    val missing = buildMap {
        if (preview.willCreateUndefinedIncome) {
            put(
                TransactionType.INCOME,
                undefined(TransactionType.INCOME)
            )
        }
        if (preview.willCreateUndefinedExpense) {
            put(
                TransactionType.EXPENSE,
                undefined(TransactionType.EXPENSE)
            )
        }
    }
    val ids = connection.batchIds(preview.validCount.toInt())
    val columns = "category_id,name,normalized_name,amount_fen," +
        "transaction_date,created_at,updated_at"
    val sql = if (ids == null) {
        "INSERT INTO transactions($columns) VALUES(?,?,?,?,?,?,?)"
    } else {
        "INSERT INTO transactions($columns,id) VALUES(?,?,?,?,?,?,?,?)"
    }
    connection.compileStatement(sql).use { stmt ->
        sheet.rows(skip) { index, row ->
            caller.ensureActive()
            var slot = 1
            stmt.bindLong(slot++, row.categoryId.takeIf { it != 0L } ?: missing.getValue(row.type))
            stmt.bindString(slot++, row.name)
            stmt.bindString(slot++, NameRules.normalize(row.name))
            stmt.bindLong(slot++, row.amount)
            stmt.bindString(slot++, row.date)
            stmt.bindLong(slot++, base - index)
            stmt.bindLong(slot++, base - index)
            if (ids != null) stmt.bindLong(slot, ids[index])
            if (stmt.executeInsert() !in 1..MAX_RECORD_ID) throw Rejected(AppError.REVISION_LIMIT)
        }
    }
    transactionIds.afterBatch()
}

internal fun SupportSQLiteDatabase.commitSheet(preview: SpreadsheetPreview, recovery: String) {
    val sql = """UPDATE ledger_metadata SET recovery_key=?, revision=revision+1
        WHERE id=1 AND ledger_id=? AND revision=? AND revision < 9223372036854775807"""
    compileStatement(sql).use { stmt ->
        var index = 1
        stmt.bindString(index++, recovery)
        stmt.bindString(index++, preview.ledgerId)
        stmt.bindLong(index, preview.revision)
        if (stmt.executeUpdateDelete() != 1) throw Rejected(AppError.LEDGER_CHANGED)
    }
}
