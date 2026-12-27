package com.asterfall.accountbook.data.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import java.io.File
import java.time.Instant
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

internal data class BookVersion(val id: String, val revision: Long, val recovery: String)

internal fun SupportSQLiteDatabase.versionInfo(): BookVersion =
    query("SELECT ledger_id,revision,recovery_key FROM ledger_metadata WHERE id=1").use {
        check(it.moveToFirst())
        BookVersion(it.getString(0), it.getLong(1), it.getString(2))
    }

internal fun SupportSQLiteDatabase.counts(): BookCounts {
    val sql = """SELECT COUNT(CASE WHEN c.type='INCOME' THEN 1 END),
        COUNT(CASE WHEN c.type='EXPENSE' THEN 1 END), (SELECT COUNT(*) FROM categories),
        (SELECT COUNT(*) FROM capture_mappings), (SELECT COUNT(*) FROM custom_icons)
        FROM transactions t JOIN categories c ON c.id=t.category_id"""
    return query(sql).use {
        check(it.moveToFirst())
        var index = 0
        BookCounts(
            it.getLong(index++),
            it.getLong(index++),
            it.getLong(index++),
            it.getLong(index++),
            it.getLong(index)
        )
    }
}

// 调用期间持有会话 gate，所有本机业务写入均已串行化；不启动 SQLite 写事务。
internal class DatabaseSnapshot(
    private val db: SupportSQLiteDatabase,
    private val context: CoroutineContext
) : BookSource {
    fun write(file: File, now: Instant): BackupInfo {
        val info = BackupInfo(now, db.versionInfo().revision, db.counts())
        writeArchive(file, this, info)
        return info
    }

    override fun customIcons(accept: (CustomIconEntity) -> Unit) {
        db.query("SELECT * FROM custom_icons ORDER BY icon_key").use { rows ->
            val key = rows.getColumnIndexOrThrow("icon_key")
            val hash = rows.getColumnIndexOrThrow("content_sha256")
            val mode = rows.getColumnIndexOrThrow("default_display_mode")
            val bytes = rows.getColumnIndexOrThrow("image_bytes")
            val created = rows.getColumnIndexOrThrow("created_at")
            while (rows.moveToNext()) {
                context.ensureActive()
                val row = CustomIconEntity(
                    rows.getString(key),
                    rows.getString(hash),
                    IconDisplayMode.valueOf(rows.getString(mode)),
                    rows.getBlob(bytes),
                    rows.getLong(created)
                )
                accept(row)
            }
        }
    }

    override fun categories(accept: (CategoryEntity) -> Unit) {
        db.query("SELECT * FROM categories ORDER BY id").use { cursor ->
            val id = cursor.getColumnIndexOrThrow("id")
            val type = cursor.getColumnIndexOrThrow("type")
            val name = cursor.getColumnIndexOrThrow("name")
            val normalized = cursor.getColumnIndexOrThrow("normalized_name")
            val icon = cursor.getColumnIndexOrThrow("icon_key")
            val preset = cursor.getColumnIndexOrThrow("is_preset")
            val enabled = cursor.getColumnIndexOrThrow("is_enabled")
            val order = cursor.getColumnIndexOrThrow("sort_order")
            val original = cursor.getColumnIndexOrThrow("original_icon_key")
            val mode = cursor.getColumnIndexOrThrow("icon_display_mode")
            val originalMode = cursor.getColumnIndexOrThrow("original_icon_display_mode")
            while (cursor.moveToNext()) {
                context.ensureActive()
                val row = CategoryEntity(
                    cursor.getLong(id),
                    TransactionType.valueOf(cursor.getString(type)),
                    cursor.getString(name),
                    cursor.getString(normalized),
                    cursor.getString(icon),
                    cursor.getInt(preset) == 1,
                    cursor.getInt(enabled) == 1,
                    cursor.getInt(order),
                    cursor.getString(original),
                    IconDisplayMode.valueOf(cursor.getString(mode)),
                    IconDisplayMode.valueOf(cursor.getString(originalMode))
                )
                accept(row)
            }
        }
    }

    override fun mappings(accept: (CaptureMappingEntity) -> Unit) {
        db.query("SELECT * FROM capture_mappings ORDER BY id").use { cursor ->
            val id = cursor.getColumnIndexOrThrow("id")
            val type = cursor.getColumnIndexOrThrow("type")
            val source = cursor.getColumnIndexOrThrow("source_name")
            val normalized = cursor.getColumnIndexOrThrow("normalized_source_name")
            val target = cursor.getColumnIndexOrThrow("target_name")
            val category = cursor.getColumnIndexOrThrow("target_category_id")
            while (cursor.moveToNext()) {
                context.ensureActive()
                val row = CaptureMappingEntity(
                    cursor.getLong(id),
                    TransactionType.valueOf(cursor.getString(type)),
                    cursor.getString(source),
                    cursor.getString(normalized),
                    if (cursor.isNull(target)) null else cursor.getString(target),
                    if (cursor.isNull(category)) null else cursor.getLong(category)
                )
                accept(row)
            }
        }
    }

    override fun transactions(accept: (TransactionEntity) -> Unit) {
        db.query("SELECT * FROM transactions ORDER BY id").use { cursor ->
            val id = cursor.getColumnIndexOrThrow("id")
            val category = cursor.getColumnIndexOrThrow("category_id")
            val name = cursor.getColumnIndexOrThrow("name")
            val normalized = cursor.getColumnIndexOrThrow("normalized_name")
            val amount = cursor.getColumnIndexOrThrow("amount_fen")
            val date = cursor.getColumnIndexOrThrow("transaction_date")
            val created = cursor.getColumnIndexOrThrow("created_at")
            val updated = cursor.getColumnIndexOrThrow("updated_at")
            while (cursor.moveToNext()) {
                context.ensureActive()
                val row = TransactionEntity(
                    cursor.getLong(id),
                    cursor.getLong(category),
                    cursor.getString(name),
                    cursor.getString(normalized),
                    cursor.getLong(amount),
                    cursor.getString(date),
                    cursor.getLong(created),
                    cursor.getLong(updated)
                )
                accept(row)
            }
        }
    }
}
