package com.asterfall.accountbook.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.OpenPlan
import com.asterfall.accountbook.data.storage.requireLedger
import com.asterfall.accountbook.domain.rule.NameRules
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// 仅复用同一笔两阶段提交已持有的门锁，其他写入照常排队。
private suspend inline fun <T> Mutex.withSessionLock(owner: Any?, action: () -> T): T =
    if (owner != null && holdsLock(owner)) action() else withLock(owner, action)

// 每次重新打开都生成不同的会话对象，不能仅按持久库 ID 接受旧命令。
internal class LedgerSession(
    val id: String,
    val database: LedgerDatabase,
    val guard: SessionGuard
) {
    val transactionIds = RecordIds("transactions")
    val categoryIds = RecordIds("categories")
    val mappingIds = RecordIds("capture_mappings")
    val replacement = MutableStateFlow<RoomHandle?>(null)
    val handle = RoomHandle(this)
    val connection get() = database.openHelper.readableDatabase
}

class LedgerSessionManager internal constructor(
    private val context: Context,
    testStore: ActiveLedgerStore?
) {
    constructor(context: Context) : this(context.applicationContext, null)

    // getDatabasePath 和私有目录访问可能触发 I/O，延迟到首次开库。
    private val store by lazy {
        testStore ?: ActiveLedgerStore(
            context.getDatabasePath("ledger.db"),
            File(context.filesDir, "ledger"),
            File(context.noBackupFilesDir, "ledger")
        )
    }

    internal val captureStore by lazy {
        val directory = testStore?.local?.parentFile ?: context.noBackupFilesDir
        AutoCaptureStore(context, File(directory, "auto_capture.db"))
    }
    private val gate = Mutex()
    private val opener by lazy { LedgerOpener(context, store) { captureStore } }

    @Volatile private var active: LedgerSession? = null
    internal var changed: (String, Long) -> Unit = { _, _ -> }

    // 仅在 gate 内调用。后台打开的会话可能没有前台观察者负责关闭。
    private fun liveLocked(): LedgerSession? {
        val session = active
        if (session != null && session.guard.invalidation.value != null) {
            active = null
            runCatching { session.database.close() }
        }
        return active
    }

    internal fun current(session: LedgerSession) =
        active === session && session.guard.invalidation.value == null

    internal suspend fun <T> exclusive(
        session: LedgerSession,
        owner: Any? = null,
        block: suspend () -> T
    ): T = withContext(Dispatchers.IO) {
        gate.withSessionLock(owner) {
            val current = liveLocked()
            session.guard.checkActive()
            if (current !== session) throw LedgerFault(LedgerProblem.STALE_SESSION)
            if (store.inspect() != OpenPlan.Existing(session.id, pending = false)) {
                throw LedgerFault(LedgerProblem.MISMATCH)
            }
            verifyIdentity(session.connection, session.id)
            block()
        }
    }

    // 仅在 exclusive 内调用。预开独立连接，避免提交后开库失败或旧句柄撤销新连接。
    internal suspend fun replaceLocked(
        session: LedgerSession,
        onCommitted: () -> Unit,
        install: (SupportSQLiteDatabase) -> Unit
    ) {
        check(active === session && gate.isLocked)
        val next = opener.connect(session.id)
        try {
            val caller = currentCoroutineContext()
            caller.ensureActive()
            withContext(NonCancellable) {
                session.database.withTransaction {
                    install(session.connection)
                    session.guard.checkActive()
                    caller.ensureActive()
                }
                onCommitted()
                active = next
                session.replacement.value = next.handle
            }
        } finally {
            val retired = if (active === next) session else next
            retired.guard.revoke()
            runCatching { retired.database.close() }
        }
    }

    internal suspend fun open(): LedgerSession = withContext(Dispatchers.IO) {
        gate.withLock {
            liveLocked()?.let {
                it.guard.checkActive()
                return@withLock it
            }
            try {
                when (val plan = store.inspect()) {
                    OpenPlan.Fresh -> {
                        val id = UUID.randomUUID().toString()
                        store.begin(id)
                        // 完成建表事务后关闭并用既有库路径复开，验证成功后才发布。
                        opener.connect(id, BootstrapMode.FRESH).database.close()
                        publish(id, pending = true)
                    }

                    is OpenPlan.Existing -> publish(plan.id, plan.pending)

                    is OpenPlan.Switching -> opener.finish(plan)
                }.also { active = it }
            } catch (failure: IOException) {
                throw LedgerFault(LedgerProblem.UNAVAILABLE, failure)
            } catch (failure: SQLiteException) {
                throw LedgerFault(failure.problem(), failure)
            } catch (failure: IllegalStateException) {
                throw failure.asLedgerFault(LedgerProblem.CORRUPT)
            }
        }
    }

    private fun publish(id: String, pending: Boolean): LedgerSession {
        val session = opener.connect(id)
        var published = false
        try {
            if (pending) verifySeed(session.database.openHelper.readableDatabase)
            session.guard.checkActive()
            store.publish(id)
            published = true
            return session
        } finally {
            if (!published) session.database.close()
        }
    }

    // 后台只接受已发布的配对，不创建、不续建、不推进切换指针。
    internal suspend fun openExistingOnly(): LedgerSession? = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                val session = liveLocked()
                val plan = store.inspect() as? OpenPlan.Existing
                if (plan == null || plan.pending) return@withLock null
                if (session == null) {
                    opener.connect(plan.id).also { active = it }
                } else {
                    session.guard.checkActive()
                    verifyIdentity(session.connection, plan.id)
                    session.takeIf { it.id == plan.id }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    internal suspend fun <T> faultExclusive(block: suspend (LedgerOpener) -> T): T = gate.withLock {
        requireLedger(liveLocked() == null, LedgerProblem.STALE_SESSION)
        block(opener)
    }

    internal suspend fun <T> write(
        session: LedgerSession,
        notifyChanged: Boolean = true,
        owner: Any? = null,
        operation: (SupportSQLiteDatabase) -> T
    ): T = withContext(Dispatchers.IO) {
        gate.withSessionLock(owner) {
            val current = liveLocked()
            session.guard.checkActive()
            if (current !== session) throw LedgerFault(LedgerProblem.STALE_SESSION)
            try {
                if (store.inspect() != OpenPlan.Existing(session.id, pending = false)) {
                    throw LedgerFault(LedgerProblem.MISMATCH)
                }
                val before = session.connection.versionInfo().revision
                val (value, after) = session.database.withTransaction {
                    val db = session.database.openHelper.writableDatabase
                    verifyIdentity(db, session.id)
                    val result = operation(db)
                    session.guard.checkActive()
                    result to db.versionInfo().revision
                }
                if (notifyChanged && after != before) changed(session.id, after)
                value
            } catch (failure: SQLiteDatabaseCorruptException) {
                session.guard.corruption(failure)
            } catch (failure: SQLiteFullException) {
                throw LedgerFault(LedgerProblem.NO_SPACE, failure)
            } catch (failure: SQLiteDiskIOException) {
                session.guard.revoke(LedgerProblem.UNAVAILABLE)
                throw LedgerFault(LedgerProblem.UNAVAILABLE, failure)
            } catch (failure: IOException) {
                session.guard.revoke(LedgerProblem.UNAVAILABLE)
                throw LedgerFault(LedgerProblem.UNAVAILABLE, failure)
            } catch (failure: LedgerFault) {
                session.guard.revoke(failure.problem)
                throw failure
            }
        }
    }

    internal suspend fun close(expected: LedgerSession? = null) = withContext(Dispatchers.IO) {
        gate.withLock {
            val session = active
            if (expected != null && expected !== session) return@withLock
            active = null
            session?.guard?.revoke()
            session?.database?.close()
            Unit
        }
    }
}

internal fun IllegalStateException.asLedgerFault(problem: LedgerProblem): LedgerFault {
    if (this is kotlinx.coroutines.CancellationException) throw this
    return LedgerFault(problem, this)
}

internal fun SQLiteException.problem(default: LedgerProblem = LedgerProblem.UNAVAILABLE) =
    when (this) {
        is SQLiteFullException -> LedgerProblem.NO_SPACE
        is SQLiteDatabaseCorruptException -> LedgerProblem.CORRUPT
        is SQLiteDiskIOException -> LedgerProblem.UNAVAILABLE
        else -> default
    }

private fun verifySeed(db: SupportSQLiteDatabase) {
    val sql = "SELECT revision FROM ledger_metadata WHERE id=1 AND recovery_key='' " +
        "AND NOT EXISTS(SELECT 1 FROM transactions) " +
        "AND NOT EXISTS(SELECT 1 FROM capture_mappings) " +
        "AND NOT EXISTS(SELECT 1 FROM custom_icons) " +
        "AND NOT EXISTS(SELECT 1 FROM categories WHERE original_icon_key<>icon_key " +
        "OR icon_display_mode<>'FOLLOW_THEME' OR original_icon_display_mode<>'FOLLOW_THEME')"
    db.query(sql).use {
        if (!it.moveToFirst() || it.getLong(0) != 0L) throw LedgerFault(LedgerProblem.INCOMPLETE)
    }
    val categories = "SELECT type,name,icon_key,normalized_name,is_enabled,is_preset,sort_order " +
        "FROM categories ORDER BY id"
    db.query(categories).use {
        val normalized = it.getColumnIndexOrThrow("normalized_name")
        val enabled = it.getColumnIndexOrThrow("is_enabled")
        val presetFlag = it.getColumnIndexOrThrow("is_preset")
        val sortOrder = it.getColumnIndexOrThrow("sort_order")
        for ((preset, order) in PresetCategories.ordered) {
            requireLedger(it.moveToNext(), LedgerProblem.INCOMPLETE)
            val matches = it.getString(0) == preset.type.name && it.getString(1) == preset.name
            val expected = if (preset.isEnabled) 1 else 0
            val flags = it.getInt(enabled) == expected && it.getInt(presetFlag) == 1
            val nameValid = it.getString(normalized) == NameRules.normalize(preset.name)
            requireLedger(matches && nameValid && flags, LedgerProblem.INCOMPLETE)
            requireLedger(it.getString(2) == preset.iconKey, LedgerProblem.INCOMPLETE)
            requireLedger(it.getInt(sortOrder) == order, LedgerProblem.INCOMPLETE)
        }
        requireLedger(!it.moveToNext(), LedgerProblem.INCOMPLETE)
    }
}
