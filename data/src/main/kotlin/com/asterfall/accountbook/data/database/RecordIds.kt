package com.asterfall.accountbook.data.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.backup.MAX_RECORD_ID
import com.asterfall.accountbook.domain.result.AppError

// 每表、每会话独立，只在 gate 内的写事务中使用。整本替换会换会话，不能在预开库时读旧序列。
internal class RecordIds(private val table: String) {
    private var automatic = false

    inline fun insert(session: LedgerSession, write: (Long) -> Long): Long {
        // 首次写入检查序列。普通新增沿用 Room 自增，直到分配到上限才需要再次检查。
        val requested = if (automatic) 0L else next(session.connection)
        val inserted = write(requested)
        if (inserted !in 1..MAX_RECORD_ID) throw Rejected(AppError.REVISION_LIMIT)
        automatic = requested == 0L && inserted < MAX_RECORD_ID
        return inserted
    }

    fun afterBatch() {
        automatic = false
    }

    private fun next(db: SupportSQLiteDatabase): Long {
        val sql = """SELECT CASE
            WHEN NOT EXISTS (SELECT 1 FROM sqlite_sequence
                WHERE name='$table' AND seq >= $MAX_RECORD_ID) THEN 0
            WHEN NOT EXISTS (SELECT 1 FROM $table WHERE id=1) THEN 1
            ELSE (SELECT t.id + 1 FROM $table t LEFT JOIN $table n ON n.id=t.id + 1
                WHERE n.id IS NULL AND t.id < $MAX_RECORD_ID ORDER BY t.id LIMIT 1)
            END"""
        return db.query(sql).use {
            if (!it.moveToFirst() || it.isNull(0)) throw Rejected(AppError.REVISION_LIMIT)
            it.getLong(0)
        }
    }
}
