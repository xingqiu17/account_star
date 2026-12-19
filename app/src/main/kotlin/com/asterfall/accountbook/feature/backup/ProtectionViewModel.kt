package com.asterfall.accountbook.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BackupRepository
import com.asterfall.accountbook.domain.repository.BookInfo
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ProtectionState(
    val info: BookInfo? = null,
    val preview: BackupPreview? = null,
    val restoring: Boolean = false,
    val busy: Boolean = false,
    val exported: String? = null,
    val error: AppError? = null
)

@HiltViewModel
internal class ProtectionViewModel @Inject constructor(
    private val backups: BackupRepository,
    private val copies: CopyRepository,
    private val clock: Clock
) : ViewModel() {
    val status = copies.status
    val state = MutableStateFlow(ProtectionState())
    private var session: LedgerHandle? = null
    private val current get() = state.value

    init {
        viewModelScope.launch {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { current.preview?.let { backups.discard(it) } }
            }
        }
    }

    fun activate(handle: LedgerHandle) {
        if (session === handle) return
        session = handle
        val obsolete = current.preview
        state.value = ProtectionState()
        viewModelScope.launch(Dispatchers.IO) {
            obsolete?.let { backups.discard(it) }
            copies.activate(handle)
        }
    }

    fun inspect() {
        if (current.preview != null || current.exported != null || current.error != null) return
        run { handle ->
            when (val result = backups.inspect(handle)) {
                is AppResult.Success -> ProtectionState(info = result.data)
                is AppResult.Failure -> ProtectionState(error = result.error)
            }
        }
    }

    fun manualName() = BackupNames.manual(clock.instant())

    fun export(uri: String) = run { handle ->
        when (val result = backups.export(handle, uri)) {
            is AppResult.Success -> current.copy(exported = result.data)
            is AppResult.Failure -> current.copy(error = result.error)
        }
    }

    fun preview(uri: String?) = run { handle ->
        when (val result = backups.preview(handle, uri)) {
            is AppResult.Success -> current.copy(preview = result.data, restoring = uri == null)
            is AppResult.Failure -> current.copy(error = result.error)
        }
    }

    fun confirm() = run { handle ->
        val preview = requireNotNull(current.preview)
        val result = backups.replace(handle, preview)
        current.copy(preview = null, error = (result as? AppResult.Failure)?.error)
    }

    fun dismiss() = run {
        current.preview?.let { backups.discard(it) }
        current.copy(preview = null, error = null, exported = null)
    }

    fun configure(tree: String?) = run {
        val result = withContext(Dispatchers.IO) { copies.configure(tree) }
        current.copy(error = (result as? AppResult.Failure)?.error)
    }

    fun retry() = copies.retry()

    private fun run(operation: suspend (LedgerHandle) -> ProtectionState) {
        val handle = session ?: return
        if (current.busy) return
        state.value = current.copy(busy = true)
        viewModelScope.launch {
            val updated = operation(handle)
            if (session === handle) state.value = updated.copy(busy = false)
        }
    }
}
