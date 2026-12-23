package com.asterfall.accountbook.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.BookInfo
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.SpreadsheetImportOutcome
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.repository.SpreadsheetRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ProtectionState(
    val info: BookInfo? = null,
    val inspecting: Boolean = false,
    val busy: Boolean = false,
    val preview: BackupPreview? = null,
    val restoring: Boolean = false,
    val spreadsheetPreview: SpreadsheetPreview? = null,
    val skipDuplicates: Boolean = true,
    val exported: String? = null,
    val exportedExcel: String? = null,
    val imported: SpreadsheetImportOutcome? = null,
    val error: AppError? = null
)

@HiltViewModel
internal class ProtectionViewModel @Inject constructor(
    backups: BackupRepository,
    copies: CopyRepository,
    private val spreadsheets: SpreadsheetRepository,
    private val clock: Clock
) : ProtectionSession(backups, copies) {
    fun manualName() = BackupNames.manual(clock.instant())

    fun excelName() = BackupNames.excel(clock.instant())

    fun export(uri: String) = run { handle ->
        when (val result = backups.export(handle, uri)) {
            is AppResult.Success -> ProtectionState(info, exported = result.data)
            is AppResult.Failure -> ProtectionState(info, error = result.error)
        }
    }

    fun exportExcel(uri: String) = run { handle ->
        when (val result = spreadsheets.exportXlsx(handle, uri)) {
            is AppResult.Success -> ProtectionState(info, exportedExcel = result.data)
            is AppResult.Failure -> ProtectionState(info, error = result.error)
        }
    }

    fun preview(uri: String?) = run { handle ->
        discard(this)
        val base = ProtectionState(info)
        when (val result = backups.preview(handle, uri)) {
            is AppResult.Success -> base.copy(preview = result.data, restoring = uri == null)
            is AppResult.Failure -> ProtectionState(info, error = result.error)
        }
    }

    fun previewSpreadsheet(uri: String) = run { handle ->
        discard(this)
        when (val result = spreadsheets.previewImport(handle, uri)) {
            is AppResult.Success -> ProtectionState(info, spreadsheetPreview = result.data)
            is AppResult.Failure -> ProtectionState(info, error = result.error)
        }
    }

    fun confirm() = run { handle ->
        val result = backups.replace(handle, requireNotNull(preview))
        ProtectionState(info, error = (result as? AppResult.Failure)?.error)
    }

    fun confirmSpreadsheet() {
        val current = state.value
        val sheet = current.spreadsheetPreview ?: return
        if (sheet.summary(current.skipDuplicates).validCount == 0L) return
        run { handle ->
            when (val result = spreadsheets.appendImport(handle, sheet, skipDuplicates)) {
                is AppResult.Success -> ProtectionState(info, imported = result.data)
                is AppResult.Failure -> ProtectionState(info, error = result.error)
            }
        }
    }

    override suspend fun discard(obsolete: ProtectionState) {
        obsolete.preview?.let { backups.discard(it) }
        obsolete.spreadsheetPreview?.let { spreadsheets.discard(it) }
    }

    fun configure(tree: String?) = run {
        val result = withContext(Dispatchers.IO) { copies.configure(tree) }
        ProtectionState(info, error = (result as? AppResult.Failure)?.error)
    }
}

internal fun ProtectionViewModel.setSkipDuplicates(skip: Boolean) {
    val current = state.value
    if (current.spreadsheetPreview?.canImportFull == true) {
        state.value = current.copy(skipDuplicates = skip)
    }
}

internal abstract class ProtectionSession(
    protected val backups: BackupRepository,
    protected val copies: CopyRepository
) : ViewModel() {
    val status = copies.status
    val state = MutableStateFlow(ProtectionState())
    private var session: LedgerHandle? = null
    private val current get() = state.value
    private var inspectJob: Job? = null
    private var inspectGeneration = 0L

    fun retry() = copies.retry()

    fun activate(handle: LedgerHandle) {
        if (session === handle) return
        reset(handle)
        viewModelScope.launch(Dispatchers.IO) { copies.activate(handle) }
    }

    override fun onCleared() = reset(null)

    private fun reset(handle: LedgerHandle?) {
        session = handle
        cancelInspection()
        val obsolete = current
        state.value = ProtectionState()
        discardLater(obsolete)
    }

    private fun cancelInspection() {
        inspectGeneration++
        inspectJob?.cancel()
    }

    fun inspect() {
        val handle = session ?: return
        if (current.busy) return
        cancelInspection()
        val gen = inspectGeneration
        state.value = current.copy(inspecting = true)
        inspectJob = viewModelScope.launch {
            val result = backups.inspect(handle)
            if (session === handle && gen == inspectGeneration && !current.busy) {
                val info = (result as? AppResult.Success)?.data ?: current.info
                state.value = current.copy(info = info, inspecting = false)
            }
        }
    }

    fun dismiss() {
        val obsolete = current
        state.value = ProtectionState(obsolete.info, obsolete.inspecting, obsolete.busy)
        discardLater(obsolete)
        if (current.info == null && !current.busy && !current.inspecting) inspect()
    }

    protected abstract suspend fun discard(obsolete: ProtectionState)

    private fun discardLater(obsolete: ProtectionState) {
        if (obsolete.preview != null || obsolete.spreadsheetPreview != null) {
            // onCleared 时作用域已取消，仍需释放暂存文件。
            viewModelScope.launch(NonCancellable) { discard(obsolete) }
        }
    }

    protected fun run(operation: suspend ProtectionState.(LedgerHandle) -> ProtectionState) {
        val handle = session ?: return
        if (current.busy) return
        cancelInspection()
        val previous = current
        state.value = ProtectionState(info = previous.info, busy = true)
        viewModelScope.launch {
            val updated = previous.operation(handle)
            if (session === handle) {
                state.value = updated
                if (updated.imported != null || updated.info == null) inspect()
            } else {
                discard(updated)
            }
        }
    }
}
