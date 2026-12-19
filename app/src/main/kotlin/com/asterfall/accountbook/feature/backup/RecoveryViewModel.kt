package com.asterfall.accountbook.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.repository.DiagnosticEvent
import com.asterfall.accountbook.domain.repository.DiagnosticModule
import com.asterfall.accountbook.domain.repository.Diagnostics
import com.asterfall.accountbook.domain.repository.FaultRecovery
import com.asterfall.accountbook.domain.repository.RecoveryPreview
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface RecoveryState {
    data object Idle : RecoveryState
    data object Busy : RecoveryState
    data object Reopen : RecoveryState
    data class Confirm(val preview: RecoveryPreview) : RecoveryState
    data class Failed(val error: AppError, val installing: Boolean) : RecoveryState
}

@HiltViewModel
internal class RecoveryViewModel @Inject constructor(
    private val recovery: FaultRecovery,
    private val diagnostics: Diagnostics
) : ViewModel() {
    val state = MutableStateFlow<RecoveryState>(RecoveryState.Idle)
    val details = MutableStateFlow<String?>(null)
    val exported = MutableStateFlow<Boolean?>(null)

    init {
        viewModelScope.launch {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { discard() }
            }
        }
    }

    fun report(error: AppError) {
        diagnostics.report(DiagnosticModule.LEDGER, DiagnosticEvent.OPEN, error)
    }

    fun preview(uri: String) {
        if (!state.compareAndSet(RecoveryState.Idle, RecoveryState.Busy)) return
        viewModelScope.launch {
            state.value = when (val result = recovery.preview(uri)) {
                is AppResult.Success -> RecoveryState.Confirm(result.data)
                is AppResult.Failure -> failure(result.error, false)
            }
        }
    }

    fun confirm() {
        val pending = state.value as? RecoveryState.Confirm ?: return
        state.value = RecoveryState.Busy
        viewModelScope.launch {
            state.value = when (val result = recovery.recover(pending.preview)) {
                is AppResult.Success -> RecoveryState.Reopen
                is AppResult.Failure -> failure(result.error, true)
            }
        }
    }

    private fun failure(error: AppError, installing: Boolean): RecoveryState.Failed {
        val event = if (installing) DiagnosticEvent.SWITCH else DiagnosticEvent.PREVIEW
        diagnostics.report(DiagnosticModule.RECOVERY, event, error)
        return RecoveryState.Failed(error, installing)
    }

    fun dismiss() {
        if (state.value != RecoveryState.Busy) viewModelScope.launch { discard() }
    }

    private suspend fun discard() {
        val current = state.value
        state.value = RecoveryState.Idle
        if (current is RecoveryState.Confirm) recovery.discard(current.preview)
    }

    fun inspect() {
        viewModelScope.launch { details.value = diagnostics.details() }
    }

    fun export(uri: String) {
        viewModelScope.launch { exported.value = diagnostics.export(uri) is AppResult.Success }
    }
}
