package com.asterfall.accountbook.feature.backup

import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.BookInfo
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.SpreadsheetImportOutcome
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.repository.SpreadsheetRepository
import com.asterfall.accountbook.domain.repository.SpreadsheetSummary
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.time.Clock
import java.time.Instant
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProtectionViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = Store()
    private val model = ProtectionViewModel(store, store, store, Clock.systemUTC())
    private val state get() = model.state.value
    private val info = BookInfo(BookCounts(2, 1, 1), store.backup.source, null)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        model.activate(Handle())
    }

    @After
    fun teardown() = Dispatchers.resetMain()

    private fun drain() = dispatcher.scheduler.runCurrent()

    @Test
    fun retryOnlyRequestsCopyAndKeepsLastSuccess() {
        assertTrue(model.status.value.failed)
        model.retry()
        assertEquals(1, store.retries)
        assertEquals(42L, model.status.value.syncedRevision)
        assertEquals(1234L, model.status.value.lastSuccessAtMillis)
    }

    @Test
    fun inspectionIsSilentAndOnlyLatestResultApplies() {
        model.inspect()
        assertEquals(ProtectionState(inspecting = true), state)
        drain()
        model.inspect()
        drain()
        store.reads.last().resume(AppResult.Success(info))
        store.reads.first().resume(AppResult.Success(info.copy(recovery = null)))
        drain()
        assertEquals(ProtectionState(info), state)
        model.inspect()
        drain()
        assertEquals(ProtectionState(info, inspecting = true), state)
        store.reads.last().resume(AppResult.Failure(AppError.NO_SPACE))
        drain()
        assertEquals(ProtectionState(info), state)
    }

    private fun interruptFirstInspection(uri: String) {
        model.inspect()
        drain()
        model.previewSpreadsheet(uri)
        drain()
        assertEquals(2, store.reads.size)
        assertTrue(state.inspecting)
        assertFalse(state.busy)
    }

    @Test
    fun failedPreviewRestartsInterruptedFirstInspectionAndKeepsError() {
        interruptFirstInspection("invalid")
        store.reads.last().resume(AppResult.Success(info))
        drain()
        assertEquals(ProtectionState(info, error = AppError.INVALID_SPREADSHEET), state)
        assertTrue(!state.busy && state.info != null)
    }

    @Test
    fun dismissRetriesMissingInfoAfterPreviewRefreshFails() {
        interruptFirstInspection("sheet")
        store.reads.last().resume(AppResult.Failure(AppError.NO_SPACE))
        drain()
        assertEquals(ProtectionState(spreadsheetPreview = store.sheet), state)
        model.dismiss()
        drain()
        assertEquals(3, store.reads.size)
        assertEquals(ProtectionState(inspecting = true), state)
        store.reads.last().resume(AppResult.Success(info))
        drain()
        assertEquals(ProtectionState(info), state)
        assertTrue(!state.busy && state.info != null)
    }

    @Test
    fun lateInspectionCannotReplacePreviewSuccessOrError() {
        val actions = listOf<() -> Unit>(
            { model.preview(null) },
            { model.previewSpreadsheet("sheet") },
            { model.export("book") },
            { model.exportExcel("excel") },
            { model.previewSpreadsheet("invalid") }
        )
        actions.forEach { action ->
            model.inspect()
            drain()
            val oldRead = store.reads.last()
            action()
            assertTrue(state.busy)
            assertFalse(state.inspecting)
            drain()
            val feedback = state
            oldRead.resume(AppResult.Success(info))
            drain()
            assertEquals(feedback, state)
            model.inspect()
            drain()
            store.reads.last().resume(AppResult.Success(info))
            drain()
            assertEquals(feedback.copy(info = info, inspecting = false), state)
            model.dismiss()
            assertEquals(ProtectionState(info), state)
        }
    }

    @Test
    fun switchingAndDismissingReleaseBothKindsOfPreview() {
        model.preview(null)
        drain()
        val refreshing = ProtectionState(inspecting = true)
        assertEquals(refreshing.copy(preview = store.backup, restoring = true), state)
        model.previewSpreadsheet("sheet")
        drain()
        assertEquals(refreshing.copy(spreadsheetPreview = store.sheet), state)
        model.preview("book")
        drain()
        assertEquals(refreshing.copy(preview = store.backup), state)
        assertEquals(listOf("book", "sheet"), store.discarded)
        model.dismiss()
        assertEquals(refreshing, state)
        drain()
        model.previewSpreadsheet("sheet")
        drain()
        model.dismiss()
        assertEquals(refreshing, state)
        drain()
        assertEquals(listOf("book", "sheet", "book", "sheet"), store.discarded)
    }

    @Test
    fun selectionControlsAppendAndResetsForNewFile() {
        model.previewSpreadsheet("sheet")
        drain()
        assertTrue(state.skipDuplicates)
        model.setSkipDuplicates(false)
        assertFalse(state.skipDuplicates)
        model.confirmSpreadsheet()
        drain()
        assertEquals(SpreadsheetImportOutcome(2, 1), state.imported)
        model.previewSpreadsheet("next")
        drain()
        assertTrue(state.skipDuplicates)
    }

    @Test
    fun capacityLocksDedupAndEmptySelectionCannotSubmit() {
        store.sheet = store.sheet.copy(canImportFull = false)
        model.previewSpreadsheet("sheet")
        drain()
        model.setSkipDuplicates(false)
        assertTrue(state.skipDuplicates)
        store.sheet = store.sheet.copy(
            canImportFull = true,
            dedup = SpreadsheetSummary(0, 0, 0, 0, 0, 0, false, false)
        )
        model.previewSpreadsheet("duplicates")
        drain()
        model.confirmSpreadsheet()
        drain()
        assertEquals(store.sheet, state.spreadsheetPreview)
        model.setSkipDuplicates(false)
        model.confirmSpreadsheet()
        drain()
        assertEquals(SpreadsheetImportOutcome(2, 1), state.imported)
    }

    @Test
    fun appendRefreshesCountsAndRecoveryWithoutHidingOutcome() {
        model.previewSpreadsheet("sheet")
        drain()
        store.reads.single().resume(AppResult.Success(info.copy(recovery = null)))
        drain()
        model.confirmSpreadsheet()
        model.inspect()
        assertTrue(state.busy)
        drain()
        val success = ProtectionState(
            info.copy(recovery = null),
            imported = SpreadsheetImportOutcome(1, 1)
        )
        assertEquals(success.copy(inspecting = true), state)
        store.reads.last().resume(AppResult.Success(info))
        drain()
        assertEquals(success.copy(info = info), state)
        model.dismiss()
        assertEquals(ProtectionState(info), state)
    }

    @Test
    fun switchingSessionDiscardsOldAndLatePreviewsOnly() {
        model.preview(null)
        drain()
        model.activate(Handle())
        model.previewSpreadsheet("late")
        drain()
        model.activate(Handle())
        model.previewSpreadsheet("sheet")
        drain()
        store.reads.first().resume(AppResult.Success(info))
        store.pending.resume(AppResult.Success(store.sheet.copy(token = "late")))
        drain()
        assertEquals(ProtectionState(inspecting = true, spreadsheetPreview = store.sheet), state)
        model.activate(Handle())
        drain()
        assertEquals(ProtectionState(), state)
        assertEquals(listOf("book", "late", "sheet"), store.discarded)
    }

    @Test
    fun spreadsheetErrorsHaveDistinctMessages() {
        assertEquals(R.string.spreadsheet_invalid, AppError.INVALID_SPREADSHEET.messageId())
        val reasons = SpreadsheetIssueReason.entries
        assertEquals(reasons.size, reasons.map { it.messageId() }.distinct().size)
    }
}

private class Handle : LedgerHandle {
    override val invalidation = emptyFlow<AppError>()
}

private class Store :
    BackupRepository,
    CopyRepository,
    SpreadsheetRepository {
    var retries = 0
    override val status = MutableStateFlow(
        CopyStatus(CopyState.RETRY, syncedRevision = 42, lastSuccessAtMillis = 1234)
    )
    private val counts = BookCounts(1, 0, 1)
    val backup = BackupPreview("book", BackupInfo(Instant.EPOCH, 1, counts), "id", 1, counts)
    private val summary = SpreadsheetSummary(1, 1, 1, 1, 0, 0, false, false)
    var sheet = SpreadsheetPreview(
        "sheet", "test.csv", "id", 1, summary, summary.copy(incomeCount = 2, incomeTotalFen = 2),
        1, true, 0, emptyList()
    )
    val discarded = mutableListOf<String>()
    val reads = mutableListOf<Continuation<AppResult<BookInfo>>>()
    lateinit var pending: Continuation<AppResult<SpreadsheetPreview>>

    override suspend fun activate(handle: LedgerHandle) = Unit
    override suspend fun configure(directory: String?) = AppResult.Success(Unit)
    override fun retry() {
        retries++
    }

    // 模拟取消后仍返回结果的仓储。
    override suspend fun inspect(handle: LedgerHandle): AppResult<BookInfo> =
        suspendCoroutine { reads.add(it) }

    override suspend fun export(handle: LedgerHandle, uri: String) = AppResult.Success(uri)
    override suspend fun exportXlsx(handle: LedgerHandle, uri: String) = AppResult.Success(uri)
    override suspend fun preview(handle: LedgerHandle, uri: String?) = AppResult.Success(backup)
    override suspend fun replace(handle: LedgerHandle, preview: BackupPreview) = error("unexpected")
    override suspend fun previewImport(
        handle: LedgerHandle,
        uri: String
    ): AppResult<SpreadsheetPreview> = when (uri) {
        "invalid" -> AppResult.Failure(AppError.INVALID_SPREADSHEET)
        "late" -> suspendCoroutine { pending = it }
        else -> AppResult.Success(sheet)
    }

    override suspend fun appendImport(
        handle: LedgerHandle,
        preview: SpreadsheetPreview,
        skipDuplicates: Boolean
    ) = with(preview.summary(skipDuplicates)) {
        AppResult.Success(SpreadsheetImportOutcome(incomeCount, expenseCount))
    }

    override suspend fun discard(preview: BackupPreview) {
        discarded.add(preview.token)
    }

    override suspend fun discard(preview: SpreadsheetPreview) {
        discarded.add(preview.token)
    }
}
