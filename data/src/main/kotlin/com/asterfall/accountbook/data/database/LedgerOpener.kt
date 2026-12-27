package com.asterfall.accountbook.data.database

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.backup.BookVersion
import com.asterfall.accountbook.data.backup.ImportStage
import com.asterfall.accountbook.data.backup.MAX_RECORD_ID
import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerSwitch
import com.asterfall.accountbook.data.storage.OpenPlan
import java.io.File
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

internal class LedgerOpener(
    private val context: Context,
    private val store: ActiveLedgerStore,
    private val capture: () -> AutoCaptureStore
) {
    fun connect(
        id: String,
        mode: BootstrapMode = BootstrapMode.EXISTING,
        file: File = store.database
    ): LedgerSession {
        val guard = SessionGuard()
        val create = mode != BootstrapMode.EXISTING
        val room = Room.databaseBuilder(context, LedgerDatabase::class.java, file.name)
            .openHelperFactory(SafeOpenHelperFactory(file, create, guard, id))
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .addCallback(LedgerInitializer(id, mode))
            .build()
        var opened = false
        try {
            room.openHelper.writableDatabase
            opened = true
            return LedgerSession(id, room, guard)
        } finally {
            if (!opened) room.close()
        }
    }

    suspend fun recover(stage: ImportStage) {
        val id = UUID.randomUUID().toString()
        val switch = LedgerSwitch(store, OpenPlan.Switching(id, "restore-$id.db"))
        switch.prepare()
        var marked = false
        try {
            val session = connect(id, BootstrapMode.RECOVERY, switch.staged)
            val job = currentCoroutineContext().job
            try {
                session.database.withTransaction { stage.load(session.connection, job) }
                session.connection.checkpoint()
            } finally {
                session.database.close()
            }
            verify(switch.staged, id, stage)
            job.ensureActive()
            switch.preserveAndMark()
            marked = true
            publish(switch, stage)
        } finally {
            if (!marked) switch.staged.delete()
        }
    }

    fun finish(plan: OpenPlan.Switching): LedgerSession {
        publish(LedgerSwitch(store, plan), null)
        return connect(plan.id)
    }

    private fun publish(switch: LedgerSwitch, stage: ImportStage?) {
        val local = capture()
        val id = switch.plan.id
        switch.finish(local.transitions::pendingReplacement) { verify(it, id, stage) }
        finishCaptureSync { local.replay("$id|") }
    }

    private fun verify(file: File, id: String, stage: ImportStage?) {
        val session = connect(id, file = file)
        try {
            val db = session.connection
            check(db.versionInfo() == BookVersion(id, 0, ""))
            db.query("PRAGMA integrity_check").use { rows ->
                check(rows.moveToFirst() && rows.getString(0) == "ok" && !rows.moveToNext())
            }
            val enabled = """SELECT COUNT(DISTINCT type) FROM categories
                WHERE is_enabled=1 AND type IN ('INCOME','EXPENSE')"""
            db.query(enabled).use { check(it.moveToFirst() && it.getInt(0) == 2) }
            if (stage == null) db.verifyIconReferences() else stage.verify(db)
            db.verifySequences()
            db.checkpoint()
        } finally {
            session.database.close()
        }
    }
}

internal fun SupportSQLiteDatabase.verifySequences() {
    verifySequence("categories")
    verifySequence("transactions")
    verifySequence("capture_mappings")
}

private fun SupportSQLiteDatabase.verifySequence(table: String) {
    val query = """SELECT COALESCE(MAX(id),0),
        COALESCE((SELECT seq FROM sqlite_sequence WHERE name='$table'),0) FROM $table"""
    query(query).use {
        check(it.moveToFirst() && it.getLong(1) in it.getLong(0)..MAX_RECORD_ID)
    }
}

private fun SupportSQLiteDatabase.checkpoint() {
    query("PRAGMA wal_checkpoint(TRUNCATE)").use {
        check(it.moveToFirst() && it.getInt(0) == 0 && it.getInt(1) == it.getInt(2))
    }
}
