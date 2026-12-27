package com.asterfall.accountbook.data.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.database.verifyIconReferences
import com.asterfall.accountbook.data.database.verifySequences
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.result.AppError
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

private const val INSERT_ICON = """INSERT INTO custom_icons
    (icon_key,content_sha256,default_display_mode,created_at,image_bytes) VALUES(?,?,?,?,?)"""
private const val INSERT_CATEGORY = """INSERT INTO categories
    (id,type,name,normalized_name,icon_key,is_preset,is_enabled,sort_order,
    original_icon_key,icon_display_mode,original_icon_display_mode) VALUES(?,?,?,?,?,?,?,?,?,?,?)"""
private const val INSERT_ENTRY = """INSERT INTO transactions
    (id,category_id,name,normalized_name,amount_fen,transaction_date,created_at,updated_at)
    VALUES(?,?,?,?,?,?,?,?)"""
private const val INSERT_MAPPING = """INSERT INTO capture_mappings
    (id,type,source_name,normalized_source_name,target_name,target_category_id)
    VALUES(?,?,?,?,?,?)"""
private const val SWITCH = """UPDATE ledger_metadata SET recovery_key=?, revision=revision+1
    WHERE id=1 AND ledger_id=? AND revision=? AND revision < 9223372036854775807"""

// 只在校验阶段解压。事务内按固定字段顺序逐行读取私有暂存，复用编译语句，保留原始 ID。
internal class ImportStage(private val file: File, private val source: BackupInfo) {
    private val totals = StageTotals()
    fun prepare(archive: File, today: LocalDate, webp: WebpIconValidator = WebpIconValidator()) {
        DataOutputStream(file.outputStream().buffered()).use { output ->
            require(readArchive(archive, today, StageWriter(output, totals), webp) == source)
        }
    }

    fun load(db: SupportSQLiteDatabase, job: Job) {
        val counts = source.counts
        db.execSQL("DELETE FROM capture_mappings")
        db.execSQL("DELETE FROM transactions")
        db.execSQL("DELETE FROM categories")
        db.execSQL("DELETE FROM custom_icons")
        DataInputStream(file.inputStream().buffered()).use { input ->
            db.compileStatement(INSERT_ICON).use { statement ->
                repeat(counts.customIcons.toInt()) {
                    job.ensureActive()
                    statement.icon(input)
                }
            }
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
            db.compileStatement(INSERT_MAPPING).use { statement ->
                repeat(counts.mappings.toInt()) {
                    job.ensureActive()
                    statement.mapping(input)
                }
            }
            check(input.read() == -1)
        }
        // DELETE 不回退 AUTOINCREMENT。仅整本替换时在同一事务内按新内容重建序列。
        db.execSQL(
            """DELETE FROM sqlite_sequence
                WHERE name IN ('categories','transactions','capture_mappings')"""
        )
        db.execSQL(
            """INSERT INTO sqlite_sequence(name,seq)
                SELECT 'categories',COALESCE(MAX(id),0) FROM categories
                UNION ALL SELECT 'transactions',COALESCE(MAX(id),0) FROM transactions
                UNION ALL SELECT 'capture_mappings',COALESCE(MAX(id),0) FROM capture_mappings"""
        )
        db.verifySequences()
        verify(db)
    }

    fun verify(db: SupportSQLiteDatabase) {
        check(db.counts() == source.counts)
        totals.verify(db)
        db.verifyIconReferences()
        db.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) }
    }

    fun install(db: SupportSQLiteDatabase, preview: BackupPreview, recovery: String, job: Job) {
        load(db, job)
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

private class StageTotals {
    private val incomeIds = mutableSetOf<Long>()
    private var income = 0L
    private var expense = 0L

    fun add(row: CategoryEntity) {
        if (row.type == TransactionType.INCOME) incomeIds.add(row.id)
    }

    fun add(row: TransactionEntity) {
        if (row.categoryId in incomeIds) income += row.amountFen else expense += row.amountFen
    }

    fun verify(db: SupportSQLiteDatabase) {
        val query = """SELECT SUM(CASE WHEN c.type='INCOME' THEN t.amount_fen ELSE 0 END),
            SUM(CASE WHEN c.type='EXPENSE' THEN t.amount_fen ELSE 0 END)
            FROM transactions t JOIN categories c ON c.id=t.category_id"""
        db.query(query).use {
            check(it.moveToFirst() && it.getLong(0) == income && it.getLong(1) == expense)
        }
    }
}

private class StageWriter(private val output: DataOutputStream, private val totals: StageTotals) :
    BookSink {
    override fun customIcon(row: CustomIconEntity) = with(output) {
        writeUTF(row.iconKey)
        writeUTF(row.contentSha256)
        writeUTF(row.defaultDisplayMode.name)
        writeLong(row.createdAt)
        writeInt(row.imageBytes.size)
        write(row.imageBytes)
    }

    override fun category(row: CategoryEntity) = with(output) {
        totals.add(row)
        writeLong(row.id)
        writeUTF(row.type.name)
        writeUTF(row.name)
        writeUTF(row.normalizedName)
        writeUTF(row.iconKey)
        writeBoolean(row.isPreset)
        writeBoolean(row.isEnabled)
        writeInt(row.sortOrder)
        writeUTF(row.originalIconKey)
        writeUTF(row.iconDisplayMode.name)
        writeUTF(row.originalIconDisplayMode.name)
    }

    override fun mapping(row: CaptureMappingEntity) {
        output.writeLong(row.id)
        output.writeUTF(row.type.name)
        output.writeUTF(row.sourceName)
        output.writeUTF(row.normalizedSourceName)
        output.writeBoolean(row.targetName != null)
        row.targetName?.let(output::writeUTF)
        output.writeBoolean(row.targetCategoryId != null)
        row.targetCategoryId?.let(output::writeLong)
    }

    override fun transaction(row: TransactionEntity) = with(output) {
        totals.add(row)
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

private fun SupportSQLiteStatement.icon(input: DataInputStream) {
    var index = 1
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindLong(index++, input.readLong())
    val size = input.readInt()
    bounded(size in 1..CategoryIconKeys.MAX_CUSTOM_ICON_BYTES)
    bindBlob(index, ByteArray(size).also(input::readFully))
    check(executeInsert() >= 0)
}

private fun SupportSQLiteStatement.category(input: DataInputStream) {
    var index = 1
    bindLong(index++, input.readLong())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindLong(index++, if (input.readBoolean()) 1 else 0)
    bindLong(index++, if (input.readBoolean()) 1 else 0)
    bindLong(index++, input.readInt().toLong())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index, input.readUTF())
    check(executeInsert() >= 0)
}

private fun SupportSQLiteStatement.mapping(input: DataInputStream) {
    var index = 1
    bindLong(index++, input.readLong())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    bindString(index++, input.readUTF())
    if (input.readBoolean()) bindString(index, input.readUTF()) else bindNull(index)
    index++
    if (input.readBoolean()) bindLong(index, input.readLong()) else bindNull(index)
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
