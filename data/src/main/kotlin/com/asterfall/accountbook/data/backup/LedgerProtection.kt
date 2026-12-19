package com.asterfall.accountbook.data.backup

import android.content.Context
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.session
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class LedgerProtection(context: Context, manager: LedgerSessionManager, calendar: LedgerCalendar) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val files = BookFiles(
        { File(context.noBackupFilesDir, "ledger") },
        AndroidDocuments(context.contentResolver),
        calendar
    )
    private val records = PreferenceCopyRecords(scope) {
        File(context.noBackupFilesDir, "copies.preferences_pb")
    }
    private val coordinator = CopyCoordinator(
        LedgerCopySource(manager, files),
        records,
        scope,
        calendar::nowMillis
    )
    val backups: BackupRepository = BookTransfers(manager, files, coordinator)
    val copies: CopyRepository = coordinator

    init {
        manager.changed = coordinator::onLedgerChanged
    }
}

internal class LedgerCopySource(
    private val manager: LedgerSessionManager,
    private val files: BookFiles
) : CopySource {
    override suspend fun version(handle: LedgerHandle) = manager.exclusive(handle.session) {
        handle.session.connection.versionInfo()
    }

    override fun current(handle: LedgerHandle) = manager.current(handle.session)

    override fun authorize(tree: String) = files.documents.authorize(tree)

    override fun verified(record: CopyRecord): Boolean {
        val document = record.latest ?: return false
        return runCatching {
            files.verify(document).sourceRevision == record.status.syncedRevision
        }.getOrDefault(false)
    }

    override suspend fun write(handle: LedgerHandle, record: CopyRecord) =
        files.snapshot(manager, handle.session) { snapshot ->
            val tree = requireNotNull(record.status.directoryUri)
            val uri = files.documents.create(tree, snapshot.info)
            require(uri != record.latest?.uri && uri != record.previous?.uri)
            currentCoroutineContext().ensureActive()
            val document = files.publish(snapshot, uri)
            val version = BookVersion(handle.session.id, snapshot.info.sourceRevision, "")
            Published(document, version)
        }

    override fun cleanup(tree: String, document: DocumentRef) {
        files.verify(document)
        files.documents.remove(tree, document)
    }
}
