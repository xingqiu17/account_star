package com.asterfall.accountbook.data.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.RoomHandle
import com.asterfall.accountbook.data.database.session
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.data.storage.DiagnosticLog
import com.asterfall.accountbook.data.storage.LocalDiagnostics
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.DiagnosticEvent
import com.asterfall.accountbook.domain.repository.DiagnosticModule
import com.asterfall.accountbook.domain.repository.Diagnostics
import com.asterfall.accountbook.domain.repository.FaultRecovery
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.SpreadsheetRepository
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class LedgerProtection(
    context: Context,
    private val manager: LedgerSessionManager,
    calendar: LedgerCalendar
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val files = BookFiles(
        { File(context.noBackupFilesDir, "ledger") },
        AndroidDocuments(context.contentResolver),
        calendar,
        WebpIconValidator.android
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
    val spreadsheets: SpreadsheetRepository = SpreadsheetTransfers(manager, files, coordinator)
    val copies: CopyRepository = coordinator
    val recovery: FaultRecovery = IsolatedRecovery(manager, files, coordinator)
    private val log = DiagnosticLog(
        { File(context.noBackupFilesDir, "ledger/logs") },
        { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() },
        Build.VERSION.SDK_INT,
        calendar::nowMillis
    )
    val diagnostics: Diagnostics = LocalDiagnostics(log, scope) { uri ->
        checkNotNull(context.contentResolver.openOutputStream(Uri.parse(uri), "wt"))
    }

    suspend fun syncBackground(handle: LedgerHandle, revision: Long) {
        coordinator.onLedgerChanged("", revision, handle)
    }

    internal suspend fun compensate(ticket: CopyTicket) {
        val result = protectedResult {
            if (!ticket.accepts(records.read(), ticket.ledger)) return@protectedResult
            val session = manager.openExistingOnly() ?: return@protectedResult
            if (session.id == ticket.ledger) coordinator.compensate(RoomHandle(session), ticket)
        }
        if (result is AppResult.Failure) {
            diagnostics.report(DiagnosticModule.WORKER, DiagnosticEvent.SYNC, result.error)
        }
    }

    init {
        coordinator.enqueue = context::enqueueCopy
        coordinator.report = { diagnostics.report(DiagnosticModule.COPY, DiagnosticEvent.SYNC, it) }
        manager.changed = { id, revision ->
            scope.launch { coordinator.onLedgerChanged(id, revision) }
        }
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
    override fun available(tree: String) = files.documents.available(tree)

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
