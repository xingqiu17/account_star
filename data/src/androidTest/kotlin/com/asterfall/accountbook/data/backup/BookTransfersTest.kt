package com.asterfall.accountbook.data.backup

import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.RoomLedgerAccess
import com.asterfall.accountbook.data.database.RoomTransactionRepository
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.LedgerSessionEvent
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class LocalDocuments(private val root: File) : BackupDocuments {
    var corrupt = false
    override fun open(uri: String) = File(root, uri).inputStream()
    override fun name(uri: String) = uri
    override fun authorize(tree: String) = tree
    override fun create(tree: String, info: BackupInfo) =
        BackupNames.automatic(info, root.list().orEmpty().toSet())
    override fun remove(tree: String, document: DocumentRef) {
        File(root, document.uri).delete()
    }
    override fun write(uri: String, file: File) {
        val output = file.copyTo(File(root, uri), overwrite = true)
        if (corrupt) output.appendText("!")
    }
}

private fun <T> AppResult<T>.success() = (this as AppResult.Success).data

class BookTransfersTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)
    private val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    private val calendar = LedgerCalendar(clock)
    private val entry =
        NewTransaction(Money(100), 1, TransactionType.EXPENSE, "测试", calendar.today())
    private val job = Job()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val manager by lazy {
        val store = ActiveLedgerStore(
            File(temp.root, "db/ledger.db"),
            File(temp.root, "files"),
            File(temp.root, "local")
        )
        LedgerSessionManager(context, store)
    }
    private val docs by lazy { LocalDocuments(temp.newFolder()) }
    private val home by lazy { temp.newFolder() }
    private val files by lazy { BookFiles({ home }, docs, calendar) }
    private val records by lazy {
        PreferenceCopyRecords(scope) { File(temp.root, "copies.preferences_pb") }
    }
    private val copies by lazy {
        CopyCoordinator(LedgerCopySource(manager, files), records, scope, clock::millis)
    }
    private val transfers by lazy { BookTransfers(manager, files, copies) }
    private val transactions by lazy { RoomTransactionRepository(manager, calendar) }
    private val access by lazy { RoomLedgerAccess(manager) }

    private fun fixture(block: suspend (LedgerHandle) -> Unit) = runBlocking {
        try {
            val handle = access.open().success()
            manager.changed = copies::onLedgerChanged
            copies.activate(handle)
            block(handle)
        } finally {
            job.cancelAndJoin()
            manager.close()
        }
    }

    @Test
    fun fixedPreviewReplacesSessionAndRecoveryRotates() = fixture { original ->
        transfers.export(original, "source").success()
        transactions.add(original, entry).success()
        val preview = transfers.preview(original, "source").success()
        transfers.export(original, "source").success()
        transfers.replace(original, preview).success()
        val replaced = original.events.first() as LedgerSessionEvent.Replaced
        val current = replaced.newHandle
        assertEquals(AppResult.Failure(AppError.STALE_SESSION), transactions.add(original, entry))
        access.close(original)
        val info = transfers.inspect(current).success()
        assertEquals(0L, info.counts.expense)
        assertEquals(1L, info.recovery?.counts?.expense)
        val undo = transfers.preview(current, null).success()
        assertEquals(preview.ledgerId, undo.ledgerId)
        assertEquals(2L, undo.revision)
        transfers.replace(current, undo).success()
        val restored = (current.events.first() as LedgerSessionEvent.Replaced).newHandle
        val restoredInfo = transfers.inspect(restored).success()
        assertEquals(1L, restoredInfo.counts.expense)
        assertEquals(0L, restoredInfo.recovery?.counts?.expense)
        assertEquals(1, File(home, "recovery").listFiles().orEmpty().size)
        assertEquals(2L, transactions.add(restored, entry).success())
        assertTrue(File(home, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun stalePreviewAndRecoveryFailureKeepOriginalAndCommittedPoint() = fixture { original ->
        transfers.export(original, "source").success()
        val stale = transfers.preview(original, "source").success()
        transactions.add(original, entry).success()
        assertEquals(AppResult.Failure(AppError.LEDGER_CHANGED), transfers.replace(original, stale))
        assertFalse(original.isReplaced)
        transfers.replace(original, transfers.preview(original, "source").success()).success()
        val current = (original.events.first() as LedgerSessionEvent.Replaced).newHandle
        val before = transfers.inspect(current).success()
        val unavailable = temp.newFolder()
        File(unavailable, "recovery").createNewFile()
        val other = BookTransfers(manager, BookFiles({ unavailable }, docs, calendar), copies)
        val fixed = other.preview(current, "source").success()
        assertEquals(AppResult.Failure(AppError.RECOVERY_FAILED), other.replace(current, fixed))
        assertFalse(current.isReplaced)
        assertEquals(before, transfers.inspect(current).success())
        val cancel = transfers.preview(current, null).success()
        transfers.discard(cancel)
        assertTrue(File(home, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun concurrentExportHasOneVersionAndManualWriteDoesNotRotate() = fixture { handle ->
        coroutineScope {
            val export = async { transfers.export(handle, "source") }
            transactions.add(handle, entry).success()
            export.await().success()
        }
        val preview = transfers.preview(handle, "source").success()
        assertEquals(preview.source.sourceRevision, preview.source.counts.expense)
        assertEquals(1L, preview.revision)
        transfers.discard(preview)
        assertEquals(CopyState.DISABLED, copies.status.value.state)
    }

    @Test
    fun failedReadbackNeverRotatesPersistedGenerations() = fixture { handle ->
        withTimeout(15_000) {
            copies.configure("test").success()
            val initial = copies.status.first { it.state == CopyState.CURRENT }
            assertEquals(0L, initial.syncedRevision)
            val latest = records.read().latest
            docs.corrupt = true
            copies.retry()
            copies.status.first { it.failed }
            assertEquals(latest, records.read().latest)
            docs.corrupt = false
            copies.retry()
            copies.status.first { it.state == CopyState.CURRENT }
            assertEquals(latest, records.read().previous)
            transfers.export(handle, "manual").success()
            assertEquals(latest, records.read().previous)
        }
    }
}
