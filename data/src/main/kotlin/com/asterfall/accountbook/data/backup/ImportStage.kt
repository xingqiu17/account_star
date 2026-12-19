package com.asterfall.accountbook.data.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.result.AppError
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

private const val INSERT_CATEGORY = """INSERT INTO categories
    (id,type,name,normalized_name,icon_key,is_preset,is_enabled) VALUES(?,?,?,?,?,?,?)"""
private const val INSERT_ENTRY = """INSERT INTO transactions
    (id,category_id,name,normalized_name,amount_fen,transaction_date,created_at,updated_at)
    VALUES(?,?,?,?,?,?,?,?)"""
private const val SWITCH = """UPDATE ledger_metadata SET recovery_key=?, revision=revision+1
    WHERE id=1 AND ledger_id=? AND revision=? AND revision < 9223372036854775807"""

// 只在校验阶段解压。事务内按固定字段顺序逐行读取私有暂存，复用编译语句，保留原始 ID。
internal class ImportStage(private val file: File, private val preview: BackupPreview) {
    fun prepare(archive: File, today: LocalDate) {
        DataOutputStream(file.outputStream().buffered()).use { output ->
            require(readArchive(archive, today, StageWriter(output)) == preview.source)
        }
    }

    fun install(db: SupportSQLiteDatabase, recovery: String, job: Job) {
        val counts = preview.source.counts
        db.execSQL("DELETE FROM transactions")
        db.execSQL("DELETE FROM categories")
        DataInputStream(file.inputStream().buffered()).use { input ->
            db.compileStatement(INSERT_CATEGORY).use { statement ->
                repeat(counts.categories.toInt()) {
                    job.ensureActive()
                    statement.category(input)
                }
            }
            db.compileStatement(INSERT_ENTRY).use { statement ->
                repeat((counts.income + counts.expense).toInt()) {
                    job.ensureActive()
                    statement.transaction(input)
                }
            }
            check(input.read() == -1)
        }
        check(db.counts() == counts)
        db.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) }
        db.compileStatement(SWITCH).use {
            var index = 1
            it.bindString(index++, recovery)
            it.bindString(index++, preview.ledgerId)
            it.bindLong(index, preview.revision)
            if (it.executeUpdateDelete() != 1) throw Rejected(AppError.LEDGER_CHANGED)
        }
        job.ensureActive()
    }
}

private class StageWriter(private val output: DataOutputStream) : BookSink {
    override fun category(row: CategoryEntity) = with(output) {
        writeLong(row.id)
        writeUTF(row.type.name)
        writeUTF(row.name)
        writeUTF(row.normalizedName)
        writeUTF(row.iconKey)
        writeBoolean(row.isPreset)
        writeBoolean(row.isEnabled)
    }

    override fun transaction(row: TransactionEntity) = with(output) {
        writeLong(row.id)
        writeLong(row.categoryId)
        writeUTF(row.name)
        writeUTF(row.normalizedName)
        writeLong(row.amountFen)
        writeUTF(row.transactionDate)
        writeLong(row.createdAt)
        writeLong(row.updatedAt)
    }
}

private fun SupportSQLiteStatement.category(input: DataInputStream) {
    var index = 1
    bindLong(index++, input.readLong())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindLong(index++, if (input.readBoolean()) 1 else 0)
    bindLong(index, if (input.readBoolean()) 1 else 0)
    check(executeInsert() >= 0)
}

private fun SupportSQLiteStatement.transaction(input: DataInputStream) {
    var index = 1
    bindLong(index++, input.readLong())
    bindLong(index++, input.readLong())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindLong(index++, input.readLong())
    bindString(index++, input.readUTF())
    bindLong(index++, input.readLong())
    bindLong(index, input.readLong())
    check(executeInsert() >= 0)
}
