package com.asterfall.accountbook.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.OpenPlan
import com.asterfall.accountbook.data.storage.requireLedger
import com.asterfall.accountbook.domain.rule.NameRules
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// 每次重新打开都生成不同的会话对象，不能仅按持久库 ID 接受旧命令。
internal class LedgerSession(
    val id: String,
    val database: LedgerDatabase,
    val guard: SessionGuard,
    val enabledTypes: Set<String>
)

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

    private val gate = Mutex()
    private var active: LedgerSession? = null

    internal suspend fun open(): LedgerSession = withContext(Dispatchers.IO) {
        gate.withLock {
            val current = active
            if (current != null) {
                current.guard.checkActive()
                current
            } else {
                openChecked().also { active = it }
            }
        }
    }

    private fun openChecked(): LedgerSession = try {
        when (val plan = store.inspect()) {
            OpenPlan.Fresh -> {
                val id = UUID.randomUUID().toString()
                store.begin(id)
                // 完成建表事务后关闭并用既有库路径复开，验证成功后才发布。
                connect(id, create = true).database.close()
                publish(id, pending = true)
            }

            is OpenPlan.Existing -> publish(plan.id, plan.pending)
        }
    } catch (failure: IOException) {
        throw LedgerFault(LedgerProblem.UNAVAILABLE, failure)
    } catch (failure: SQLiteException) {
        throw LedgerFault(failure.problem(), failure)
    } catch (failure: IllegalStateException) {
        throw failure.asLedgerFault(LedgerProblem.CORRUPT)
    }

    private fun publish(id: String, pending: Boolean): LedgerSession {
        val session = connect(id, create = false)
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

    private fun connect(id: String, create: Boolean): LedgerSession {
        val guard = SessionGuard()
        val room = Room.databaseBuilder(context, LedgerDatabase::class.java, store.database.name)
            .openHelperFactory(SafeOpenHelperFactory(store.database, create, guard, id))
            .addCallback(LedgerInitializer(id))
            .build()
        var opened = false
        try {
            val db = room.openHelper.writableDatabase
            val types = db.query("SELECT DISTINCT type FROM categories WHERE is_enabled=1").use {
                buildSet { while (it.moveToNext()) add(it.getString(0)) }
            }
            opened = true
            return LedgerSession(id, room, guard, types)
        } finally {
            if (!opened) room.close()
        }
    }

    internal suspend fun <T> write(
        session: LedgerSession,
        operation: (SupportSQLiteDatabase) -> T
    ): T = withContext(Dispatchers.IO) {
        gate.withLock {
            if (active !== session) throw LedgerFault(LedgerProblem.STALE_SESSION)
            session.guard.checkActive()
            try {
                if (store.inspect() != OpenPlan.Existing(session.id, pending = false)) {
                    throw LedgerFault(LedgerProblem.MISMATCH)
                }
                session.database.withTransaction {
                    val db = session.database.openHelper.writableDatabase
                    verifyIdentity(db, session.id)
                    val result = operation(db)
                    session.guard.checkActive()
                    result
                }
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

    suspend fun close() = withContext(Dispatchers.IO) {
        gate.withLock {
            val session = active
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
        "AND NOT EXISTS(SELECT 1 FROM transactions)"
    db.query(sql).use {
        if (!it.moveToFirst() || it.getLong(0) != 0L) throw LedgerFault(LedgerProblem.INCOMPLETE)
    }
    val categories = "SELECT type,name,icon_key,normalized_name,is_enabled,is_preset " +
        "FROM categories ORDER BY id"
    db.query(categories).use {
        val normalized = it.getColumnIndexOrThrow("normalized_name")
        val enabled = it.getColumnIndexOrThrow("is_enabled")
        val presetFlag = it.getColumnIndexOrThrow("is_preset")
        for (preset in PresetCategories.all) {
            requireLedger(it.moveToNext(), LedgerProblem.INCOMPLETE)
            val matches = it.getString(0) == preset.type.name && it.getString(1) == preset.name
            val flags = it.getInt(enabled) == 1 && it.getInt(presetFlag) == 1
            val nameValid = it.getString(normalized) == NameRules.normalize(preset.name)
            requireLedger(matches && nameValid && flags, LedgerProblem.INCOMPLETE)
            requireLedger(it.getString(2) == preset.iconKey, LedgerProblem.INCOMPLETE)
        }
        requireLedger(!it.moveToNext(), LedgerProblem.INCOMPLETE)
    }
}
