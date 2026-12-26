package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.LedgerSession
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.replay
import com.asterfall.accountbook.data.database.session
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.BookInfo
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

private fun BookVersion.checkPreview(preview: BackupPreview) {
    if (id != preview.ledgerId || revision != preview.revision) {
        throw Rejected(AppError.LEDGER_CHANGED)
    }
    if (revision == Long.MAX_VALUE) throw Rejected(AppError.REVISION_LIMIT)
}

internal class BookTransfers(
    private val manager: LedgerSessionManager,
    private val files: BookFiles,
    private val coordinator: CopyCoordinator
) : BackupRepository {
    private data class Pending(val preview: BackupPreview, val snapshot: Snapshot)
    private val pending = ConcurrentHashMap<String, Pending>()

    override suspend fun inspect(handle: LedgerHandle) = withContext(Dispatchers.IO) {
        protectedResult {
            val session = handle.session
            val (counts, key) = manager.exclusive(session) {
                val db = session.connection
                db.counts() to db.versionInfo().recovery
            }
            when (val point = protectedResult { files.recovery(key) }) {
                is AppResult.Success -> BookInfo(counts, point.data.info, null)
                is AppResult.Failure -> BookInfo(counts, null, point.error)
            }
        }
    }

    override suspend fun export(handle: LedgerHandle, uri: String) = withContext(Dispatchers.IO) {
        protectedResult {
            files.snapshot(manager, handle.session) {
                files.documents.location(files.publish(it, uri))
            }
        }
    }

    override suspend fun preview(handle: LedgerHandle, uri: String?): AppResult<BackupPreview> {
        val token = UUID.randomUUID().toString()
        var retained = false
        try {
            val result = withContext(Dispatchers.IO) {
                protectedResult { freeze(handle.session, uri, token) }
            }
            retained = result is AppResult.Success
            return result
        } finally {
            if (!retained) {
                withContext(NonCancellable + Dispatchers.IO) {
                    pending.remove(token)?.snapshot?.file?.delete()
                }
            }
        }
    }

    private suspend fun freeze(session: LedgerSession, uri: String?, token: String): BackupPreview {
        val file = files.temporary()
        try {
            val hash = coordinator.paused {
                if (uri == null) {
                    manager.exclusive(session) {
                        val point = files.recovery(session.connection.versionInfo().recovery)
                        point.file.inputStream().use { it.freeze(file) }
                    }
                } else {
                    files.documents.open(uri).use { it.freeze(file) }
                }
            }
            val info = readArchive(file, files.calendar.today())
            val preview = manager.exclusive(session) {
                val db = session.connection
                val version = db.versionInfo()
                BackupPreview(token, info, version.id, version.revision, db.counts())
            }
            pending[token] = Pending(preview, Snapshot(file, info, hash))
            return preview
        } finally {
            if (!pending.containsKey(token)) file.delete()
        }
    }

    override suspend fun discard(preview: BackupPreview) {
        withContext(Dispatchers.IO) { pending.remove(preview.token)?.snapshot?.file?.delete() }
    }

    override suspend fun replace(handle: LedgerHandle, preview: BackupPreview) =
        withContext(Dispatchers.IO) {
            protectedResult {
                val fixed = pending.remove(preview.token) ?: throw Rejected(AppError.INVALID_BACKUP)
                try {
                    require(fixed.preview == preview)
                    stage(handle.session, fixed)
                } finally {
                    fixed.snapshot.file.delete()
                }
            }
        }

    private suspend fun stage(session: LedgerSession, pending: Pending) {
        val fixed = pending.snapshot
        val preview = pending.preview
        val file = files.temporary()
        try {
            require(fixed.file.length() <= MAX_ARCHIVE && fixed.file.sha256() == fixed.hash)
            val stage = ImportStage(file, preview.source)
            stage.prepare(fixed.file, files.calendar.today())
            currentCoroutineContext().ensureActive()
            coordinator.paused { commit(session, preview, stage) }
            withContext(NonCancellable) {
                session.replacement.value?.let { coordinator.activate(it) }
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun commit(session: LedgerSession, preview: BackupPreview, stage: ImportStage) {
        var previous = ""
        var created = ""
        val recovery = RecoveryCommit()
        try {
            manager.exclusive(session) {
                val version = session.connection.versionInfo()
                version.checkPreview(preview)
                previous = version.recovery
                created = when (val result = protectedResult { files.createRecovery(session) }) {
                    is AppResult.Success -> result.data
                    is AppResult.Failure -> throw Rejected(AppError.RECOVERY_FAILED)
                }
                val job = currentCoroutineContext().job
                val next = "${preview.ledgerId}|$created"
                val capture = manager.captureStore
                manager.replaceLocked(session, { recovery.confirm { capture.replay(next) } }) {
                    stage.install(it, preview, created, job)
                    capture.transitions.prepare(
                        "${preview.ledgerId}|$previous",
                        next,
                        System.currentTimeMillis()
                    )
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
