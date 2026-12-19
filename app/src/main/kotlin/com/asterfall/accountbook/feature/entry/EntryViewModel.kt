package com.asterfall.accountbook.feature.entry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.usecase.ledger.EntryDraft
import com.asterfall.accountbook.domain.usecase.ledger.SaveTransactionUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

internal enum class SaveIntent { RETURN, NEXT }

internal data class EntryUiState(
    val baseline: EntryDraft,
    val draft: EntryDraft = baseline,
    val categories: List<Category>? = null,
    val names: List<String> = emptyList(),
    val saving: Boolean = false,
    val retry: SaveIntent? = null,
    val error: AppError? = null,
    val completed: YearMonth? = null,
    val notice: YearMonth? = null,
    val fault: AppError? = null
) {
    val dirty get() = draft != baseline
    val locked get() = saving || completed != null || fault != null
}

@HiltViewModel
internal class EntryViewModel @Inject constructor(
    private val categories: CategoryRepository,
    private val transactions: TransactionRepository,
    private val save: SaveTransactionUseCase,
    calendar: LedgerCalendar
) : ViewModel() {
    val state = MutableStateFlow(EntryUiState(EntryDraft(calendar.today())))
    private val current get() = state.value
    private var handle: LedgerHandle? = null
    private var namesJob: Job? = null

    fun attach(session: LedgerHandle) {
        if (handle != null) return
        handle = session
        viewModelScope.launch {
            categories.enabled(session)
                .catch { state.value = current.copy(fault = AppError.LEDGER_UNAVAILABLE) }
                .collect { state.value = current.copy(categories = it) }
        }
    }

    private fun edit(draft: EntryDraft, error: AppError? = null) {
        if (!current.locked) state.value = current.copy(draft = draft, error = error)
    }

    fun amount(value: String) {
        val draft = current.draft
        if (AmountRules.acceptsInput(value)) {
            edit(draft.copy(amount = if (value.startsWith('.')) "0$value" else value))
        } else {
            edit(draft, AppError.INVALID_AMOUNT)
        }
    }

    fun name(value: String) {
        val result = NameRules.entry(value)
        if (result is AppResult.Failure && result.error != AppError.EMPTY_NAME) {
            edit(current.draft, result.error)
        } else {
            edit(current.draft.copy(name = value))
        }
    }

    fun date(value: LocalDate) = edit(current.draft.copy(date = value))

    fun type(value: TransactionType) {
        if (current.locked || current.draft.type == value) return
        namesJob?.cancel()
        edit(current.draft.copy(type = value, categoryId = null))
        state.value = current.copy(names = emptyList())
    }

    fun category(id: Long) {
        val session = handle ?: return
        if (current.locked) return
        namesJob?.cancel()
        edit(current.draft.copy(categoryId = id))
        state.value = current.copy(names = emptyList())
        if (current.draft.type == TransactionType.EXPENSE) {
            namesJob = viewModelScope.launch {
                transactions.names(session, id)
                    .catch { emit(emptyList()) }
                    .collect {
                        if (current.draft.categoryId ==
                            id
                        ) {
                            state.value = current.copy(names = it)
                        }
                    }
            }
        }
    }

    // 所有事件在主线程串行处理。发起协程前锁定快照，旋转和交替点击都不能再提交。
    fun submit(intent: SaveIntent, browsing: YearMonth) {
        val session = handle ?: return
        val snapshot = current
        if (snapshot.locked) return
        val action = snapshot.retry ?: intent
        state.value = snapshot.copy(saving = true, error = null)
        viewModelScope.launch {
            when (val result = save(session, snapshot.draft)) {
                is AppResult.Failure -> state.value = current.failed(action, result.error)
                is AppResult.Success -> saved(action, browsing)
            }
        }
    }

    private fun saved(intent: SaveIntent, browsing: YearMonth) {
        val draft = current.draft
        val month = YearMonth.from(draft.date)
        namesJob?.cancel()
        state.value = if (intent == SaveIntent.RETURN) {
            current.copy(completed = month, saving = false)
        } else {
            EntryUiState(
                baseline = EntryDraft(draft.date, draft.type),
                categories = current.categories,
                notice = month.takeIf { it != browsing }
            )
        }
    }

    fun dismissNotice() {
        state.value = current.copy(notice = null)
    }
}

internal fun EntryViewModel.press(key: String) {
    val value = state.value.draft.amount
    amount(if (key.isEmpty()) value.dropLast(1) else value + key)
}

private fun EntryUiState.failed(intent: SaveIntent, error: AppError): EntryUiState {
    val ready = copy(saving = false)
    return when (error) {
        AppError.NO_SPACE, AppError.WRITE_FAILED -> ready.copy(retry = intent, error = error)

        AppError.INVALID_NAME_CHARACTER, AppError.NAME_TOO_LONG, AppError.EMPTY_NAME,
        AppError.INVALID_CATEGORY, AppError.INVALID_AMOUNT, AppError.INVALID_DATE ->
            ready.copy(error = error)

        else -> ready.copy(fault = error)
    }
}
