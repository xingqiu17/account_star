package com.asterfall.accountbook.data.backup

import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import androidx.room.withTransaction
import com.asterfall.accountbook.data.database.LedgerSession
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.replay
import com.asterfall.accountbook.data.database.session
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.SpreadsheetImportOutcome
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.repository.SpreadsheetRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal suspend fun <T> sheetResult(block: suspend () -> T): AppResult<T> {
    val result = protectedResult {
        try {
            block()
        } catch (_: SQLiteFullException) {
            throw Rejected(AppError.NO_SPACE)
        } catch (_: SQLiteException) {
            throw Rejected(AppError.WRITE_FAILED)
        }
    }
    return if (result is AppResult.Failure && result.error == AppError.INVALID_BACKUP) {
        AppResult.Failure(AppError.INVALID_SPREADSHEET)
    } else {
        result
    }
}

internal class SpreadsheetTransfers(
    private val manager: LedgerSessionManager,
    private val files: BookFiles,
    private val coordinator: CopyCoordinator
) : SpreadsheetRepository {
    private val pending = ConcurrentHashMap<String, FrozenSheet>()
    private val documents get() = files.documents

    override suspend fun exportXlsx(handle: LedgerHandle, uri: String) =
        withContext(Dispatchers.IO) {
            sheetResult {
                val file = files.temporary()
                try {
                    val session = handle.session
                    val count = manager.exclusive(session) { session.connection.exportSheet(file) }
                    currentCoroutineContext().ensureActive()
                    publish(file, uri, count)
                } finally {
                    file.delete()
                }
            }
        }

    private suspend fun publish(file: File, uri: String, expected: Long): String {
        val hash = file.sha256()
        documents.write(uri, file)
        val actual = documents.open(uri).use { it.freeze(file, MAX_SPREADSHEET) }
        if (hash != actual) throw IOException()
        var rows = 0L
        val context = currentCoroutineContext()
        file.readXlsx { _, _, _ ->
            context.ensureActive()
            rows++
        }
        if (rows != expected + 1) throw IOException()
        return documents.location(DocumentRef(uri, documents.name(uri), hash))
    }

    override suspend fun previewImport(
        handle: LedgerHandle,
        uri: String
    ): AppResult<SpreadsheetPreview> {
        val token = UUID.randomUUID().toString()
        var retained = false
        try {
            val result = withContext(Dispatchers.IO) {
                sheetResult { freeze(handle.session, uri, token) }
            }
            retained = result is AppResult.Success
            return result
        } finally {
            if (!retained) remove(token)
        }
    }

    private suspend fun freeze(
        session: LedgerSession,
        uri: String,
        token: String
    ): SpreadsheetPreview {
        val source = files.temporary()
        try {
            documents.open(uri).use { it.freeze(source, MAX_SPREADSHEET) }
            val name = documents.name(uri)
            val snapshot = manager.exclusive(session) { session.connection.sheetSnapshot() }
            val target = files.temporary()
            try {
                val reader = SpreadsheetReader(source, target, snapshot, files.calendar)
                val sheet = reader.read(name, token) { start, end ->
                    manager.exclusive(session) {
                        session.connection.sheetMatches(snapshot.version, start, end)
                    }
                }
                pending[token] = sheet
                return sheet.preview
            } finally {
                if (!pending.containsKey(token)) target.delete()
            }
        } finally {
            source.delete()
        }
    }

    private suspend fun remove(token: String) {
        withContext(NonCancellable + Dispatchers.IO) { pending.remove(token)?.file?.delete() }
    }

    override suspend fun discard(preview: SpreadsheetPreview) = remove(preview.token)

    override suspend fun appendImport(
        handle: LedgerHandle,
        preview: SpreadsheetPreview,
        skipDuplicates: Boolean
    ) = withContext(Dispatchers.IO) {
        sheetResult {
            val sheet =
                pending.remove(preview.token) ?: throw Rejected(AppError.INVALID_SPREADSHEET)
            try {
                sheet.checkPreview(preview, skipDuplicates)
                coordinator.paused { commit(handle.session, sheet, skipDuplicates) }
                val summary = preview.summary(skipDuplicates)
                SpreadsheetImportOutcome(summary.incomeCount, summary.expenseCount)
            } finally {
                sheet.file.delete()
            }
        }
    }

    private suspend fun commit(session: LedgerSession, sheet: FrozenSheet, skip: Boolean) {
        val preview = sheet.preview
        var previous = ""
        var created = ""
        val recovery = RecoveryCommit()
        try {
            manager.exclusive(session) {
                val caller = currentCoroutineContext()
                session.recheck(sheet, caller, skip)
                previous = session.connection.versionInfo().recovery
                created = when (val result = protectedResult { files.createRecovery(session) }) {
                    is AppResult.Success -> result.data
                    is AppResult.Failure -> throw Rejected(AppError.RECOVERY_FAILED)
                }
                // 避免事务已经落盘但取消打断返回，导致误删新恢复点。
                withContext(NonCancellable) {
                    val next = "${preview.ledgerId}|$created"
                    session.database.withTransaction {
                        session.recheck(sheet, caller, skip)
                        session.insertSheet(sheet, files.calendar.nowMillis(), caller, skip)
                        session.connection.commitSheet(preview, created)
                        session.guard.checkActive()
                        caller.ensureActive()
                        manager.captureStore.transitions.prepare(
                            "${preview.ledgerId}|$previous",
                            next
                        )
                    }
                    recovery.confirm { manager.captureStore.replay(next) }
                }
            }
        } finally {
            val obsolete = recovery.obsolete(previous, created)
            if (obsolete.isNotEmpty()) runCatching { files.recoveryFile(obsolete).delete() }
            if (recovery.committed) {
                withContext(NonCancellable) {
                    coordinator.onLedgerChanged(preview.ledgerId, preview.revision + 1)
                }
            }
        }
    }
}
