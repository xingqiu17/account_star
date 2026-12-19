package com.asterfall.accountbook.data.database

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import android.database.sqlite.SQLiteStatement
import android.database.sqlite.SQLiteTransactionListener
import android.os.CancellationSignal
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import java.util.Locale

// 系统连接必须由安全打开器创建。这里只适配公开接口，不访问 AndroidX 内部类。
@Suppress("TooManyFunctions") // SupportSQLiteDatabase 的必需接口集中在同一连接上。
internal class SystemDatabase(private val db: SQLiteDatabase, private val guard: SessionGuard) :
    SupportSQLiteDatabase {
    override fun compileStatement(sql: String): SupportSQLiteStatement =
        SystemStatement(db.compileStatement(sql))

    override fun beginTransaction() = db.beginTransaction()
    override fun beginTransactionNonExclusive() = db.beginTransactionNonExclusive()
    override fun beginTransactionWithListener(transactionListener: SQLiteTransactionListener) =
        db.beginTransactionWithListener(transactionListener)

    override fun beginTransactionWithListenerNonExclusive(
        transactionListener: SQLiteTransactionListener
    ) = db.beginTransactionWithListenerNonExclusive(transactionListener)

    override fun endTransaction() = db.endTransaction()
    override fun setTransactionSuccessful() {
        guard.checkActive()
        db.setTransactionSuccessful()
    }
    override fun inTransaction() = db.inTransaction()
    override val isDbLockedByCurrentThread get() = db.isDbLockedByCurrentThread
    override fun yieldIfContendedSafely() = db.yieldIfContendedSafely()
    override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long) =
        db.yieldIfContendedSafely(sleepAfterYieldDelayMillis)

    override val isExecPerConnectionSQLSupported get() = true
    override fun execPerConnectionSQL(sql: String, bindArgs: Array<out Any?>?) =
        db.execPerConnectionSQL(sql, bindArgs)

    override var version: Int
        get() = db.version
        set(value) {
            db.version = value
        }
    override val maximumSize get() = db.maximumSize
    override fun setMaximumSize(numBytes: Long) = db.setMaximumSize(numBytes)
    override var pageSize: Long
        get() = db.pageSize
        set(value) {
            db.pageSize = value
        }

    override fun query(query: String) = query(SimpleSQLiteQuery(query))
    override fun query(query: String, bindArgs: Array<out Any?>) =
        query(SimpleSQLiteQuery(query, bindArgs))

    override fun query(query: SupportSQLiteQuery) = query(query, null)

    // 用 SQLiteQuery 绑定原类型，避免把 Long、NULL、BLOB 统一转为文本。
    override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor =
        db.rawQueryWithFactory(
            { _, driver, table, statement ->
                query.bindTo(SystemProgram(statement))
                SQLiteCursor(driver, table, statement)
            },
            query.sql,
            emptyArray(),
            "",
            cancellationSignal
        )

    override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues) =
        db.insertWithOnConflict(table, null, values, conflictAlgorithm)

    override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int =
        change("DELETE FROM $table", whereClause, whereArgs)

    override fun update(
        table: String,
        conflictAlgorithm: Int,
        values: ContentValues,
        whereClause: String?,
        whereArgs: Array<out Any?>?
    ): Int {
        require(values.size() > 0)
        val conflict = when (conflictAlgorithm) {
            SQLiteDatabase.CONFLICT_NONE -> ""
            SQLiteDatabase.CONFLICT_ROLLBACK -> "OR ROLLBACK "
            SQLiteDatabase.CONFLICT_ABORT -> "OR ABORT "
            SQLiteDatabase.CONFLICT_FAIL -> "OR FAIL "
            SQLiteDatabase.CONFLICT_IGNORE -> "OR IGNORE "
            SQLiteDatabase.CONFLICT_REPLACE -> "OR REPLACE "
            else -> throw IllegalArgumentException("Invalid conflict algorithm")
        }
        val columns = values.keySet().toList()
        val setters = columns.joinToString { "$it=?" }
        val args = columns.map { values.get(it) } + whereArgs.orEmpty().toList()
        return change("UPDATE $conflict$table SET $setters", whereClause, args.toTypedArray())
    }

    private fun change(sql: String, where: String?, args: Array<out Any?>?): Int {
        val suffix = if (where.isNullOrEmpty()) "" else " WHERE $where"
        return compileStatement(sql + suffix).use {
            SimpleSQLiteQuery.bind(it, args)
            it.executeUpdateDelete()
        }
    }

    override fun execSQL(sql: String) = db.execSQL(sql)
    override fun execSQL(sql: String, bindArgs: Array<out Any?>) = db.execSQL(sql, bindArgs)
    override val isReadOnly get() = db.isReadOnly
    override val isOpen get() = db.isOpen
    override fun needUpgrade(newVersion: Int) = db.needUpgrade(newVersion)
    override val path get() = db.path
    override fun setLocale(locale: Locale) = db.setLocale(locale)
    override fun setMaxSqlCacheSize(cacheSize: Int) = db.setMaxSqlCacheSize(cacheSize)
    override fun setForeignKeyConstraintsEnabled(enabled: Boolean) =
        db.setForeignKeyConstraintsEnabled(enabled)

    override fun enableWriteAheadLogging() = db.enableWriteAheadLogging()
    override fun disableWriteAheadLogging() = db.disableWriteAheadLogging()
    override val isWriteAheadLoggingEnabled get() = db.isWriteAheadLoggingEnabled
    override val attachedDbs get() = db.attachedDbs
    override val isDatabaseIntegrityOk get() = db.isDatabaseIntegrityOk
    override fun close() = db.close()
}

private open class SystemProgram(private val statement: SQLiteProgram) : SupportSQLiteProgram {
    override fun bindNull(index: Int) = statement.bindNull(index)
    override fun bindLong(index: Int, value: Long) = statement.bindLong(index, value)
    override fun bindDouble(index: Int, value: Double) = statement.bindDouble(index, value)
    override fun bindString(index: Int, value: String) = statement.bindString(index, value)
    override fun bindBlob(index: Int, value: ByteArray) = statement.bindBlob(index, value)
    override fun clearBindings() = statement.clearBindings()
    override fun close() = statement.close()
}

private class SystemStatement(private val statement: SQLiteStatement) :
    SystemProgram(statement),
    SupportSQLiteStatement {
    override fun execute() = statement.execute()
    override fun executeUpdateDelete() = statement.executeUpdateDelete()
    override fun executeInsert() = statement.executeInsert()
    override fun simpleQueryForLong() = statement.simpleQueryForLong()
    override fun simpleQueryForString(): String? = statement.simpleQueryForString()
}
