package com.asterfall.accountbook.data.database

import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.requireLedger
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class SessionGuard : DatabaseErrorHandler {
    private val failure = MutableStateFlow<LedgerProblem?>(null)
    val invalidation = failure.asStateFlow()

    fun checkActive() {
        failure.value?.let { throw LedgerFault(it) }
    }

    fun revoke(problem: LedgerProblem = LedgerProblem.STALE_SESSION) {
        failure.compareAndSet(null, problem)
    }

    // 禁止调用默认删除逻辑。中断系统打开流程，避免在损坏回调之后自动重试。
    override fun onCorruption(dbObj: SQLiteDatabase) {
        corruption()
    }

    fun corruption(source: Throwable? = null): Nothing {
        revoke(LedgerProblem.CORRUPT)
        throw LedgerFault(LedgerProblem.CORRUPT, source)
    }
}

internal class SafeOpenHelperFactory(
    private val file: File,
    create: Boolean,
    private val guard: SessionGuard,
    private val expectedId: String? = null
) : SupportSQLiteOpenHelper.Factory {
    private val creationPermit = AtomicBoolean(create)

    override fun create(
        configuration: SupportSQLiteOpenHelper.Configuration
    ): SupportSQLiteOpenHelper {
        require(!configuration.allowDataLossOnRecovery)
        require(configuration.name == file.name)
        return SafeOpenHelper(file, creationPermit, guard, configuration.callback, expectedId)
    }
}

// 新库由文件层独占创建。即使检查后文件消失，系统调用也不能创建替代文件。
internal fun openSystemDatabase(file: File, guard: SessionGuard) = SystemDatabase(
    SQLiteDatabase.openDatabase(
        file.path,
        null,
        SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        guard
    ),
    guard
)

private class SafeOpenHelper(
    private val file: File,
    private val creationPermit: AtomicBoolean,
    private val guard: SessionGuard,
    private val callback: SupportSQLiteOpenHelper.Callback,
    private val expectedId: String?
) : SupportSQLiteOpenHelper {
    private var connection: SystemDatabase? = null
    private var wal = false

    override val databaseName: String get() = file.name
    override val readableDatabase get() = writableDatabase
    override val writableDatabase: SupportSQLiteDatabase
        @Synchronized get() {
            // Room 在 finally 中重新取连接结束事务。失效后仅允许事务线程取回原连接回滚。
            connection?.takeIf { it.inTransaction() }?.let { return it }
            guard.checkActive()
            return connection ?: open().also { connection = it }
        }

    @Synchronized
    override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
        wal = enabled
        connection?.let {
            if (enabled) it.enableWriteAheadLogging() else it.disableWriteAheadLogging()
        }
    }

    private fun open(): SystemDatabase {
        val fresh = creationPermit.getAndSet(false)
        if (fresh) Files.createFile(file.toPath()) else checkHeader()

        val db = openSystemDatabase(file, guard)
        var opened = false
        try {
            configure(db, fresh)
            guard.checkActive()
            opened = true
            return db
        } finally {
            if (!opened) db.close()
        }
    }

    private fun checkHeader() {
        if (!file.isFile || Files.isSymbolicLink(file.toPath())) {
            throw LedgerFault(LedgerProblem.INCOMPLETE)
        }
        val header = "SQLite format 3\u0000".toByteArray()
        val actual = ByteArray(header.size)
        val count = file.inputStream().use { it.read(actual) }
        if (count != header.size || !actual.contentEquals(header)) guard.corruption()
    }

    private fun configure(db: SystemDatabase, fresh: Boolean) {
        val previous = db.version
        requireLedger(previous <= callback.version, LedgerProblem.UNSUPPORTED_VERSION)
        if (fresh) {
            requireLedger(previous == 0, LedgerProblem.MISMATCH)
        } else {
            requireLedger(previous > 0, LedgerProblem.INCOMPLETE)
        }
        if (!fresh && expectedId != null) {
            verifySchemaObjects(db)
            verifyIdentity(db, expectedId)
        }
        if (wal) db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        callback.onConfigure(db)
        if (previous != callback.version) {
            db.beginTransaction()
            try {
                if (fresh) callback.onCreate(db) else migrate(db, previous)
                db.version = callback.version
                guard.checkActive()
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        callback.onOpen(db)
    }

    private fun migrate(db: SystemDatabase, previous: Int) {
        try {
            callback.onUpgrade(db, previous, callback.version)
            if (expectedId != null) verifySchemaObjects(db, callback.version)
        } catch (failure: SQLiteException) {
            throw LedgerFault(failure.problem(LedgerProblem.MIGRATION_FAILED), failure)
        } catch (failure: IllegalStateException) {
            throw failure.asLedgerFault(LedgerProblem.MIGRATION_FAILED)
        }
    }

    @Synchronized
    override fun close() {
        guard.revoke()
        connection?.close()
        connection = null
    }
}
