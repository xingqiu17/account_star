package com.asterfall.accountbook.data.backup

import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.RoomAutoCaptureRepository
import com.asterfall.accountbook.data.database.RoomCategoryRepository
import com.asterfall.accountbook.data.database.RoomCustomIconRepository
import com.asterfall.accountbook.data.database.RoomLedgerAccess
import com.asterfall.accountbook.data.database.RoomTransactionRepository
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.database.session
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.DataStoreAutoCaptureSettingsRepository
import com.asterfall.accountbook.data.storage.OpenPlan
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.CategorySaveResult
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class LocalDocuments(private val root: File) : BackupDocuments {
    var corrupt = false
    var granted = true
    override fun available(tree: String) = granted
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

internal abstract class TransferFixture {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)
    protected val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
    protected val calendar = LedgerCalendar(clock)
    protected val entry =
        NewTransaction(Money(100), 1, TransactionType.EXPENSE, "测试", calendar.today())
    private val job = Job()
    protected val scope = CoroutineScope(job + Dispatchers.IO)
    protected val store by lazy {
        ActiveLedgerStore(
            File(temp.root, "db/ledger.db"),
            File(temp.root, "files"),
            File(temp.root, "local")
        )
    }
    protected val manager by lazy { LedgerSessionManager(context, store) }
    protected val docs by lazy { LocalDocuments(temp.newFolder()) }
    protected val home by lazy { temp.newFolder() }
    protected val files by lazy { BookFiles({ home }, docs, calendar) }
    protected val records by lazy {
        PreferenceCopyRecords(scope) { File(temp.root, "copies.preferences_pb") }
    }
    protected val copies by lazy {
        CopyCoordinator(LedgerCopySource(manager, files), records, scope, clock::millis)
    }
    protected val transfers by lazy { BookTransfers(manager, files, copies) }
    protected val sheets by lazy { SpreadsheetTransfers(manager, files, copies) }

    protected fun csv(text: String) {
        val file = temp.newFile().apply { writeText("日期,类别,名称,金额\n$text") }
        docs.write("sheet", file)
    }
    protected val transactions by lazy { RoomTransactionRepository(manager, calendar) }
    protected val access by lazy { RoomLedgerAccess(manager) }

    protected fun fixture(block: suspend (LedgerHandle) -> Unit) = runBlocking {
        try {
            val handle = access.open().success()
            manager.changed = { id, revision ->
                scope.launch { copies.onLedgerChanged(id, revision) }
            }
            copies.activate(handle)
            block(handle)
        } finally {
            job.cancelAndJoin()
            manager.close()
            manager.captureStore.close()
        }
    }

    protected suspend fun capture(): AutoCaptureOutcome.Saved {
        val settings = DataStoreAutoCaptureSettingsRepository(scope) {
            File(temp.root, "auto_capture.preferences_pb")
        }
        settings.setMasterEnabled(true)
        settings.setNotificationListenerEnabled(true)
        settings.setWechatNotificationEnabled(true)
        val repository = RoomAutoCaptureRepository(manager, settings, calendar)
        val signal = RawCaptureSignal(
            CaptureChannel.WECHAT_NOTIFICATION,
            "com.tencent.mm",
            "微信支付",
            "你已向测试店付款￥1",
            clock.millis()
        )
        return repository.ingest(signal) as AutoCaptureOutcome.Saved
    }

    protected suspend fun replaceFrom(handle: LedgerHandle, uri: String?): LedgerHandle {
        val preview = transfers.preview(handle, uri).success()
        transfers.replace(handle, preview).success()
        return (handle.events.first() as LedgerSessionEvent.Replaced).newHandle
    }
}

internal class BookTransfersTest : TransferFixture() {
    @Test
    fun captureInvalidatesPreviewAndReplacementClearsLocalHistory() = fixture { handle ->
        csv("2026-12-19,餐饮,其他,-1\n2026-12-19,餐饮,测试店,-1")
        val stale = sheets.previewImport(handle, "sheet").success()
        val saved = capture()
        val event = saved.captureEventId
        val changed = AppResult.Failure(AppError.LEDGER_CHANGED)
        assertEquals(changed, sheets.appendImport(handle, stale))
        val db = handle.session.connection
        assertTrue(db.versionInfo().recovery.isEmpty())
        val fresh = sheets.previewImport(handle, "sheet").success()
        assertEquals(1L, fresh.duplicateCount)
        assertEquals(1L, sheets.appendImport(handle, fresh).success().expenseCount)
        db.query("SELECT name FROM transactions ORDER BY id DESC LIMIT 1").use {
            assertTrue(it.moveToFirst())
            assertEquals("其他", it.getString(0))
        }
        val settings = DataStoreAutoCaptureSettingsRepository(scope) {
            File(temp.root, "auto_capture.preferences_pb")
        }
        val repository = RoomAutoCaptureRepository(manager, settings, calendar)
        val epoch = "${handle.session.id}|${db.versionInfo().recovery}"
        assertTrue(manager.captureStore.find(epoch, event) != null)
        assertEquals(
            saved.transactionId,
            repository.resolveEditableTransaction(event, saved.editToken)
        )
        replaceFrom(handle, null)
        val replaced = "${handle.session.id}|${db.versionInfo().recovery}"
        assertEquals(null, manager.captureStore.find(replaced, event))
        assertEquals(null, repository.resolveEditableTransaction(event, saved.editToken))
    }

    @Test
    fun frozenCsvRefreshesRoomAndXlsxAppendCanBeUndone() = fixture { handle ->
        val db = handle.session.connection
        csv("2026-01-01,餐饮,第一,-1\n2026-01-01,餐饮,第二,-2")
        val preview = sheets.previewImport(handle, "sheet").success()
        csv("2026-01-01,其他,不应写入,1")
        withTimeout(10000) {
            val ready = CompletableDeferred<Unit>()
            val refreshed = async {
                transactions.names(handle, 1).onEach { ready.complete(Unit) }.first { "第一" in it }
            }
            ready.await()
            assertEquals(2L, sheets.appendImport(handle, preview).success().expenseCount)
            assertTrue("第二" in refreshed.await())
        }
        assertEquals(0L, transfers.inspect(handle).success().recovery?.counts?.expense)
        db.execSQL("UPDATE categories SET is_enabled=0 WHERE id=1")
        assertEquals("book.xlsx", sheets.exportXlsx(handle, "book.xlsx").success())
        val next = sheets.previewImport(handle, "book.xlsx").success()
        assertEquals(0L, next.full.undefinedExpenseCount)
        assertEquals(2L, next.duplicateCount)
        val before = db.versionInfo()
        assertEquals(
            AppResult.Failure(AppError.INVALID_SPREADSHEET),
            sheets.appendImport(handle, next)
        )
        assertEquals(before, db.versionInfo())
        val full = sheets.previewImport(handle, "book.xlsx").success()
        sheets.appendImport(handle, full, skipDuplicates = false).success()
        assertFalse(handle.isReplaced)
        assertEquals(4L, db.counts().expense)
        val sql = """SELECT t.name,c.is_enabled,t.created_at,t.updated_at FROM transactions t
            JOIN categories c ON c.id=t.category_id WHERE t.id>2 ORDER BY t.created_at DESC"""
        db.query(sql).use { rows ->
            for ((index, name) in listOf("第一", "第二").withIndex()) {
                assertTrue(rows.moveToNext())
                assertEquals(name, rows.getString(0))
                assertEquals(0, rows.getInt(1))
                assertEquals(clock.millis() - index, rows.getLong(2))
                assertEquals(rows.getLong(2), rows.getLong(3))
            }
        }
        assertEquals(1, File(home, "recovery").listFiles().orEmpty().size)
        val restored = replaceFrom(handle, null)
        assertEquals(2L, transfers.inspect(restored).success().counts.expense)
    }

    @Test
    fun spreadsheetReadbackRecoveryAndRevisionFailuresLeaveLedgerUnchanged() = fixture { handle ->
        docs.corrupt = true
        val io = AppResult.Failure(AppError.BACKUP_IO)
        assertEquals(io, sheets.exportXlsx(handle, "bad.xlsx"))
        docs.corrupt = false
        csv("2026-01-01,其他,测试,1")
        val unavailable = temp.newFolder()
        File(unavailable, "recovery").createNewFile()
        val other =
            SpreadsheetTransfers(manager, BookFiles({ unavailable }, docs, calendar), copies)
        val preview = other.previewImport(handle, "sheet").success()
        val failed = AppResult.Failure(AppError.RECOVERY_FAILED)
        assertEquals(failed, other.appendImport(handle, preview))
        val db = handle.session.connection
        assertEquals(0L, db.versionInfo().revision)
        db.execSQL("UPDATE ledger_metadata SET revision=${Long.MAX_VALUE}")
        val limit = sheets.previewImport(handle, "sheet").success()
        val exhausted = AppResult.Failure(AppError.REVISION_LIMIT)
        assertEquals(exhausted, sheets.appendImport(handle, limit))
        assertEquals(0L, db.counts().income)
        assertTrue(db.versionInfo().recovery.isEmpty())
        val discarded = sheets.previewImport(handle, "sheet").success()
        sheets.discard(discarded)
        val invalid = AppResult.Failure(AppError.INVALID_SPREADSHEET)
        assertEquals(invalid, sheets.appendImport(handle, discarded))
        assertTrue(File(home, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun competingSheetsConsumeTokensAndOnlyOneRevisionWins() = fixture { handle ->
        csv("2026-01-01,其他,测试,1")
        val previews = List(2) { sheets.previewImport(handle, "sheet").success() }
        val results = coroutineScope {
            previews.map { async { sheets.appendImport(handle, it) } }.map { it.await() }
        }
        assertEquals(1, results.count { it is AppResult.Success })
        assertTrue(AppResult.Failure(AppError.LEDGER_CHANGED) in results)
        val db = handle.session.connection
        assertEquals(1L, db.versionInfo().revision)
        assertEquals(1L, db.counts().income)
        val invalid = AppResult.Failure(AppError.INVALID_SPREADSHEET)
        assertEquals(invalid, sheets.appendImport(handle, previews.first()))
        csv("")
        assertEquals(
            invalid,
            sheets.appendImport(handle, sheets.previewImport(handle, "sheet").success())
        )
        docs.write("bad", temp.newFile())
        assertEquals(invalid, sheets.previewImport(handle, "bad"))
        assertTrue(File(home, "staging").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun spreadsheetFailureRollsBackInsertedRowsAndHiddenCategory() = fixture { handle ->
        val db = handle.session.connection
        db.execSQL("DELETE FROM categories WHERE icon_key='undefined'")
        csv("2026-01-01,餐饮,已有,-1")
        sheets.appendImport(handle, sheets.previewImport(handle, "sheet").success()).success()
        val before = db.versionInfo()
        csv("2026-01-01,,第一,1\n2026-01-01,,第二,2")
        val pending = sheets.previewImport(handle, "sheet").success()
        assertTrue(pending.dedup.willCreateUndefinedIncome)
        db.execSQL(
            """CREATE TRIGGER reject_second BEFORE INSERT ON transactions WHEN NEW.name='第二'
                BEGIN SELECT RAISE(ABORT,'test'); END"""
        )
        assertEquals(AppResult.Failure(AppError.WRITE_FAILED), sheets.appendImport(handle, pending))
        assertEquals(before, db.versionInfo())
        assertEquals(39L, db.counts().categories)
        assertEquals(0L, db.counts().income)
        assertEquals(1, File(home, "recovery").listFiles().orEmpty().size)
        files.recovery(before.recovery)
        db.execSQL("DROP TRIGGER reject_second")
        db.execSQL("UPDATE sqlite_sequence SET seq=$MAX_RECORD_ID WHERE name='transactions'")
        sheets.appendImport(handle, sheets.previewImport(handle, "sheet").success()).success()
        assertEquals(40L, db.counts().categories)
        assertEquals(2L, db.counts().income)
        transfers.export(handle, "validated").success()
    }

    @Test
    fun categoryLimitIsRecheckedBeforeRecoveryAndAtPreview() = fixture { handle ->
        val db = handle.session.connection
        db.execSQL("DELETE FROM categories WHERE icon_key='undefined'")
        csv("2026-01-01,,测试,1")
        val preview = sheets.previewImport(handle, "sheet").success()
        db.execSQL(
            """WITH RECURSIVE n(i) AS (VALUES(40) UNION ALL SELECT i+1 FROM n WHERE i<$MAX_CATEGORIES)
                INSERT INTO categories(type,name,normalized_name,icon_key,original_icon_key,is_preset,is_enabled)
                SELECT 'INCOME','测试'||i,'测试'||i,'meal','meal',0,1 FROM n"""
        )
        val before = db.versionInfo()
        val limit = AppResult.Failure(AppError.BACKUP_LIMIT)
        assertEquals(limit, sheets.appendImport(handle, preview))
        assertEquals(limit, sheets.previewImport(handle, "sheet"))
        assertEquals(before, db.versionInfo())
        assertEquals(0L, db.counts().income)
        assertTrue(File(home, "recovery").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun archiveRestoresCustomCategoryOrder() = fixture { original ->
        val categories = RoomCategoryRepository(manager)
        val type = TransactionType.INCOME
        suspend fun ids(handle: LedgerHandle) = categories.enabled(handle).first()
            .filter { it.type == type }.map { it.id }
        val before = ids(original)
        categories.reorder(original, type, before.reversed()).success()
        transfers.export(original, "source").success()
        categories.reorder(original, type, before).success()
        transfers.replace(original, transfers.preview(original, "source").success()).success()
        val current = (original.events.first() as LedgerSessionEvent.Replaced).newHandle
        assertEquals(before.reversed(), ids(current))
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
    fun exhaustedArchiveIdsNeverReachMainSequences() = fixture { handle ->
        transactions.add(handle, entry).success()
        val db = handle.session.connection
        val snapshot = DatabaseSnapshot(db, currentCoroutineContext())
        val info = BackupInfo(clock.instant(), db.versionInfo().revision, db.counts())
        val sql = "SELECT name, seq FROM sqlite_sequence ORDER BY name"
        fun sequences() = db.query(sql).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getLong(1)) }
        }
        val before = sequences()
        for (category in listOf(true, false)) {
            val source = object : BookSource by snapshot {
                override fun categories(accept: (CategoryEntity) -> Unit) {
                    snapshot.categories {
                        accept(if (category && it.id == 2L) it.copy(id = Long.MAX_VALUE) else it)
                    }
                }

                override fun transactions(accept: (TransactionEntity) -> Unit) {
                    snapshot.transactions {
                        accept(if (category) it else it.copy(id = Long.MAX_VALUE))
                    }
                }
            }
            val file = temp.newFile()
            writeArchive(file, source, info)
            docs.write("invalid", file)
            val result = transfers.preview(handle, "invalid")
            assertEquals(AppResult.Failure(AppError.INVALID_BACKUP), result)
            assertEquals(before, sequences())
        }
        assertEquals(2L, transactions.add(handle, entry).success())
    }
}

internal class ArchiveTransfersTest : TransferFixture() {
    private suspend fun seedMappings(handle: LedgerHandle) {
        manager.write(handle.session) { db ->
            db.execSQL(
                """INSERT INTO capture_mappings
                    (id,type,source_name,normalized_source_name,target_name,target_category_id)
                    VALUES (7,'EXPENSE',' Shop ','shop',NULL,1),
                           (9,'INCOME','Shop','shop','测试名称',NULL)"""
            )
        }
    }

    private fun checkMappings(handle: LedgerHandle) {
        val db = handle.session.connection
        assertEquals(2L, db.counts().mappings)
        db.query("SELECT seq FROM sqlite_sequence WHERE name='capture_mappings'").use {
            assertTrue(it.moveToFirst())
            assertEquals(9L, it.getLong(0))
        }
        db.query(
            """SELECT source_name,normalized_source_name,target_name,target_category_id
                FROM capture_mappings ORDER BY id"""
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals(" Shop ", it.getString(0))
            assertEquals("shop", it.getString(1))
            assertTrue(it.isNull(2))
            assertEquals(1L, it.getLong(3))
            assertTrue(it.moveToNext())
            assertEquals("测试名称", it.getString(2))
            assertTrue(it.isNull(3))
        }
    }

    private val red = "5249464624000000574542505650384c170000002fffc03f00" +
        "0710fd8ffe070014e9ff7f8ae87fea7fff0100"

    @Test
    fun independentIconRevisionsRotateTwoCompleteCopies() = fixture { handle ->
        val library = RoomCustomIconRepository(manager)
        val bytes = red.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val mode = IconDisplayMode.ORIGINAL_COLOR
        copies.configure("tree").success()
        suspend fun synced(revision: Long) = withTimeout(15_000) {
            copies.status.first { it.state == CopyState.CURRENT && it.syncedRevision == revision }
        }
        synced(0)
        val icon = library.importIcon(handle, bytes, mode).success()
        val reused = library.importIcon(handle, bytes, IconDisplayMode.FOLLOW_THEME).success()
        assertEquals(icon, reused)
        synced(1)
        assertFalse(library.observeLibrary(handle).first().single().inUse)
        library.deleteIcon(handle, icon.iconKey).success()
        synced(2)
        val record = records.read()
        assertEquals(0L, files.verify(requireNotNull(record.latest)).counts.customIcons)
        assertEquals(1L, files.verify(requireNotNull(record.previous)).counts.customIcons)
    }

    @Test
    fun disabledOriginalSurvivesRecoveryAndFallsBackOnDeletion() = fixture { handle ->
        val library = RoomCustomIconRepository(manager)
        val categories = RoomCategoryRepository(manager)
        val bytes = red.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val mode = IconDisplayMode.ORIGINAL_COLOR
        val type = TransactionType.EXPENSE
        transfers.export(handle, "empty").success()
        val key = library.importIcon(handle, bytes, mode).success().iconKey
        val created = categories.create(handle, type, "甲", key, mode) as CategorySaveResult.Saved
        val id = created.id
        categories.setEnabled(handle, id, false).success()
        assertTrue(library.observeLibrary(handle).first().single().inUse)
        assertEquals(created, categories.update(handle, id, "乙", "meal", mode))
        assertEquals(created, categories.rename(handle, id, "丙"))
        assertFalse(library.observeLibrary(handle).first().single().inUse)
        val empty = replaceFrom(handle, "empty")
        assertTrue(library.observeLibrary(empty).first().isEmpty())
        val restored = replaceFrom(empty, null)
        val row = categories.observeAll(restored).first().single { it.id == id }
        assertEquals("丙", row.name)
        assertFalse(row.isEnabled)
        assertEquals("meal", row.iconKey)
        assertEquals(IconDisplayMode.FOLLOW_THEME, row.iconDisplayMode)
        assertEquals(key, row.originalIconKey)
        assertEquals(mode, row.originalIconDisplayMode)
        assertFalse(library.observeLibrary(restored).first().single().inUse)
        assertArrayEquals(bytes, library.loadBytes(restored, key))
        assertEquals(created, categories.update(restored, id, "丙", key, mode))
        library.deleteIcon(restored, key).success()
        val fallback = categories.observeAll(restored).first().single { it.id == id }
        assertEquals("fallback", fallback.iconKey)
        assertEquals("fallback", fallback.originalIconKey)
        assertEquals(created, categories.update(restored, id, "丁", "fallback", mode))
        val failed = CategorySaveResult.Failed(AppError.INVALID_ICON)
        assertEquals(failed, categories.create(restored, type, "戊", "fallback", mode))
    }

    @Test
    fun mappingsSurviveAutomaticCopyAndRecoveryPointWithSequenceReset() = fixture { handle ->
        transfers.export(handle, "empty").success()
        seedMappings(handle)
        copies.configure("tree").success()
        withTimeout(10_000) { copies.status.first { it.state == CopyState.CURRENT } }
        val uri = requireNotNull(records.read().latest).uri
        val preview = transfers.preview(handle, uri).success()
        assertEquals(2L, preview.source.counts.mappings)
        assertEquals(2L, preview.current.mappings)
        transfers.discard(preview)
        copies.configure(null).success()
        val empty = replaceFrom(handle, "empty")
        assertEquals(0L, empty.session.connection.counts().mappings)
        val sql = "SELECT seq FROM sqlite_sequence WHERE name='capture_mappings'"
        empty.session.connection.query(sql).use {
            assertTrue(it.moveToFirst())
            assertEquals(0L, it.getLong(0))
        }
        checkMappings(replaceFrom(empty, null))
    }

    @Test
    fun replacementResetsExhaustedSequenceEvenForEmptyTable() = fixture { handle ->
        transfers.export(handle, "empty").success()
        transactions.add(handle, entry).success()
        manager.write(handle.session) {
            it.execSQL("UPDATE sqlite_sequence SET seq=${Long.MAX_VALUE} WHERE name='transactions'")
        }
        val restored = replaceFrom(handle, "empty")
        assertEquals(1L, transactions.add(restored, entry).success())
    }

    private suspend fun importBoundary(handle: LedgerHandle): LedgerHandle {
        transactions.add(handle, entry).success()
        val db = handle.session.connection
        val snapshot = DatabaseSnapshot(db, currentCoroutineContext())
        val source = object : BookSource by snapshot {
            override fun categories(accept: (CategoryEntity) -> Unit) {
                snapshot.categories { accept(if (it.id == 1L) it.copy(id = MAX_RECORD_ID) else it) }
            }

            override fun transactions(accept: (TransactionEntity) -> Unit) {
                snapshot.transactions {
                    accept(it.copy(id = MAX_RECORD_ID, categoryId = MAX_RECORD_ID))
                }
            }
        }
        val file = temp.newFile()
        writeArchive(file, source, BackupInfo(clock.instant(), 0, db.counts()))
        docs.write("boundary", file)
        return replaceFrom(handle, "boundary")
    }

    @Test
    fun boundaryImportSupportsWritesExportReimportAndRecovery() = fixture { handle ->
        val high = importBoundary(handle)
        val categories = RoomCategoryRepository(manager)
        suspend fun append(target: LedgerHandle, number: Long) {
            // 原类别 1 已移到上限，2..41 仍被占用。
            val id = if (number == 1L) 1L else number + 40
            assertEquals(
                CategorySaveResult.Saved(id),
                categories.create(target, TransactionType.EXPENSE, "新增$number", "meal")
            )
            assertEquals(number, transactions.add(target, entry.copy(categoryId = id)).success())
        }
        for (number in 1L..10L) append(high, number)
        transfers.export(high, "high").success()
        copies.configure("tree").success()
        withTimeout(10_000) { copies.status.first { it.state == CopyState.CURRENT } }
        copies.configure(null).success()
        val imported = replaceFrom(high, "high")
        val original = transactions.getById(imported, MAX_RECORD_ID).success()
        assertEquals(MAX_RECORD_ID, original.category.id)
        assertEquals(50L, transactions.getById(imported, 10L).success().category.id)
        append(imported, 11L)
        val recovered = replaceFrom(imported, null)
        assertEquals(original, transactions.getById(recovered, MAX_RECORD_ID).success())
        append(recovered, 11L)
    }

    @Test
    fun restoringOrdinaryBookResumesNormalAutoIncrement() = fixture { handle ->
        val categories = RoomCategoryRepository(manager)
        val high = importBoundary(handle)
        val low = replaceFrom(high, null)
        assertEquals(2L, transactions.add(low, entry).success())
        assertEquals(
            CategorySaveResult.Saved(42L),
            categories.create(low, TransactionType.EXPENSE, "普通测试", "meal")
        )
        val again = replaceFrom(low, null)
        val linked = entry.copy(categoryId = MAX_RECORD_ID)
        assertEquals(1L, transactions.add(again, linked).success())
    }

    @Test
    fun reachingLimitSwitchesToGapsWithoutReopening() = fixture { handle ->
        manager.write(handle.session) {
            it.execSQL("DELETE FROM sqlite_sequence WHERE name='transactions'")
            it.execSQL(
                "INSERT INTO sqlite_sequence(name,seq) VALUES('transactions',${MAX_RECORD_ID - 2})"
            )
        }
        for (id in listOf(MAX_RECORD_ID - 1, MAX_RECORD_ID, 1L, 2L)) {
            assertEquals(id, transactions.add(handle, entry).success())
        }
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
    fun isolatedRecoveryPreservesEveryFileAndRejectsOldHandleAndTicket() = fixture { old ->
        val oldId = old.session.id
        seedMappings(old)
        manager.write(old.session) { db ->
            db.execSQL("DELETE FROM categories WHERE id=2")
            db.execSQL("UPDATE categories SET is_enabled=0 WHERE id=3")
        }
        transactions.add(old, entry).success()
        transfers.export(old, "source").success()
        val event = capture().captureEventId
        access.close(old)
        val originals = listOf("", "-wal", "-shm", "-journal").map {
            File(store.database.path + it)
        }
        originals.forEach { it.writeText("fixture-${it.name}") }
        assertEquals(null, manager.openExistingOnly())
        val recovery = IsolatedRecovery(manager, files, copies)
        val preview = recovery.preview("source").success()
        assertEquals(40L, preview.source.counts.categories)
        assertEquals(2L, preview.source.counts.mappings)
        recovery.recover(preview).success()
        assertEquals(null, manager.captureStore.find("$oldId|", event))
        val saved = File(store.local, "quarantine").listFiles()!!.single()
        originals.forEach { assertEquals("fixture-${it.name}", File(saved, it.name).readText()) }
        val handle = access.open().success()
        val current = handle.session
        assertTrue(current.id != oldId)
        assertEquals(OpenPlan.Existing(current.id, false), store.inspect())
        assertEquals(BookVersion(current.id, 0, ""), current.connection.versionInfo())
        assertEquals(40L, current.connection.counts().categories)
        checkMappings(handle)
        current.connection.query("SELECT is_enabled FROM categories WHERE id=3").use {
            assertTrue(it.moveToFirst() && it.getInt(0) == 0)
        }
        assertEquals(AppResult.Failure(AppError.STALE_SESSION), transactions.add(old, entry))
        copies.activate(handle)
        copies.compensate(handle, CopyTicket(oldId, records.read().target, 0))
        assertEquals(CopyState.DISABLED, copies.status.value.state)
        assertEquals(2L, transactions.add(handle, entry).success())
    }

    @Test
    fun preservationFailureLeavesAllOriginalFiles() = fixture { old ->
        transfers.export(old, "source").success()
        access.close(old)
        val original = store.database.readBytes()
        val locator = store.inspect()
        File(store.local, "quarantine").writeText("blocked")
        val recovery = IsolatedRecovery(manager, files, copies)
        val pending = recovery.preview("source").success()
        assertTrue(recovery.recover(pending) is AppResult.Failure)
        assertTrue(original.contentEquals(store.database.readBytes()))
        assertEquals(locator, store.inspect())
    }

    @Test
    fun missingRecoveryAndLostGrantDoNotBlockPairedLedger() = fixture { old ->
        transfers.export(old, "source").success()
        transfers.replace(old, transfers.preview(old, "source").success()).success()
        val current = (old.events.first() as LedgerSessionEvent.Replaced).newHandle
        val key = current.session.connection.versionInfo().recovery
        assertTrue(files.recoveryFile(key).delete())
        copies.configure("tree").success()
        withTimeout(10_000) { copies.status.first { it.state == CopyState.CURRENT } }
        docs.granted = false
        access.close(current)
        val reopened = access.open().success()
        copies.activate(reopened)
        assertEquals(CopyState.BLOCKED, copies.status.value.state)
        assertEquals(AppError.DIRECTORY_UNAVAILABLE, copies.status.value.lastError)
        assertEquals(null, copies.status.value.lastSuccessAtMillis)
        val info = transfers.inspect(reopened).success()
        assertEquals(AppError.RECOVERY_MISSING, info.recoveryError)
        transactions.add(reopened, entry).success()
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
