package com.asterfall.accountbook.feature.entry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.usecase.ledger.DeleteTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.EntryDraft
import com.asterfall.accountbook.domain.usecase.ledger.EntryMode
import com.asterfall.accountbook.domain.usecase.ledger.SaveTransactionUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

internal enum class SaveIntent { RETURN, NEXT, DELETE }

internal data class EntryUiState(
    val baseline: EntryDraft,
    val draft: EntryDraft = baseline,
    val mode: EntryMode = EntryMode.Create,
    val followsToday: Boolean = mode is EntryMode.Create,
    val original: Transaction? = null,
    val categories: List<Category>? = null,
    val names: List<String> = emptyList(),
    val panelOpen: Boolean = false,
    val saving: Boolean = false,
    val retry: SaveIntent? = null,
    val error: AppError? = null,
    val completed: YearMonth? = null,
    val deleted: Boolean = false,
    val notice: YearMonth? = null,
    val fault: AppError? = null
) {
    val dirty get() = draft != baseline
    val waiting get() = mode is EntryMode.Edit && original == null
    val locked get() = waiting || saving || completed != null || deleted || fault != null
}

@HiltViewModel
internal class EntryViewModel @Inject constructor(
    private val categories: CategoryRepository,
    private val transactions: TransactionRepository,
    private val save: SaveTransactionUseCase,
    private val delete: DeleteTransactionUseCase,
    private val calendar: LedgerCalendar
) : ViewModel() {
    val state = MutableStateFlow(EntryUiState(EntryDraft(calendar.today())))
    private val current get() = state.value
    private var handle: LedgerHandle? = null
    private var namesJob: Job? = null

    fun attach(
        session: LedgerHandle,
        mode: EntryMode = EntryMode.Create,
        initialCategories: List<Category>? = null
    ) {
        if (handle != null) return
        handle = session
        state.value = current.copy(
            mode = mode,
            followsToday = mode is EntryMode.Create,
            categories = initialCategories
        )
        viewModelScope.launch {
            categories.enabled(session)
                .catch { state.value = current.copy(fault = AppError.LEDGER_UNAVAILABLE) }
                .collect { state.value = current.copy(categories = it) }
        }
        if (mode is EntryMode.Edit) {
            viewModelScope.launch {
                when (val result = transactions.getById(session, mode.id)) {
                    is AppResult.Failure -> state.value = current.failed(null, result.error)

                    is AppResult.Success -> {
                        state.value = current.loaded(result.data)
                        observeNames(session, result.data.category.id)
                    }
                }
            }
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

    fun date(value: LocalDate) {
        if (current.locked) return
        state.value = current.copy(
            followsToday = current.mode is EntryMode.Create && value == calendar.today(),
            draft = current.draft.copy(date = value),
            error = null
        )
    }

    fun type(value: TransactionType) {
        if (current.locked || current.draft.type == value) return
        namesJob?.cancel()
        state.value = current.copy(
            draft = current.draft.copy(type = value, categoryId = null),
            panelOpen = false,
            names = emptyList(),
            error = null
        )
    }

    fun collapse() {
        if (!current.locked) state.value = current.copy(panelOpen = false)
    }

    fun category(id: Long) {
        val session = handle ?: return
        if (current.locked) return
        if (current.draft.categoryId == id) {
            state.value = current.copy(panelOpen = true)
        } else {
            state.value = current.copy(
                draft = current.draft.copy(categoryId = id),
                panelOpen = true,
                names = emptyList(),
                error = null
            )
            observeNames(session, id)
        }
    }

    private fun observeNames(session: LedgerHandle, id: Long) {
        namesJob?.cancel()
        if (current.draft.type == TransactionType.EXPENSE) {
            namesJob = viewModelScope.launch {
                transactions.names(session, id)
                    .catch { emit(emptyList()) }
                    .collect {
                        if (current.draft.categoryId == id) {
                            state.value = current.copy(names = it)
                        }
                    }
            }
        }
    }

    fun submit(intent: SaveIntent, browsing: YearMonth) {
        val session = handle ?: return
        syncToday(calendar.today())
        val snapshot = current
        if (snapshot.locked) return
        val action = if (intent == SaveIntent.DELETE) intent else snapshot.retry ?: intent
        state.value = snapshot.copy(
            saving = true,
            error = null,
            retry = snapshot.retry.takeUnless { action == SaveIntent.DELETE }
        )
        viewModelScope.launch {
            val result = if (action == SaveIntent.DELETE) {
                delete(session, requireNotNull(snapshot.original).id)
            } else {
                save(session, snapshot.draft, snapshot.mode, snapshot.original?.updatedAt)
            }
            when (result) {
                is AppResult.Failure -> {
                    state.value = current.failed(action, result.error)
                    syncToday(calendar.today())
                }

                is AppResult.Success -> {
                    namesJob?.cancel()
                    state.value = current.saved(action, browsing, calendar)
                }
            }
        }
    }
}

internal fun EntryViewModel.syncToday(today: LocalDate) {
    val snapshot = state.value
    if (snapshot.mode !is EntryMode.Create || snapshot.locked || !snapshot.followsToday) return
    if (snapshot.draft.date != today || snapshot.baseline.date != today) {
        state.value = snapshot.copy(
            baseline = snapshot.baseline.copy(date = today),
            draft = snapshot.draft.copy(date = today),
            error = snapshot.error.takeUnless { it == AppError.INVALID_DATE }
        )
    }
}

internal fun EntryViewModel.dismissNotice() {
    state.value = state.value.copy(notice = null)
}

internal fun EntryViewModel.press(key: String) {
    val value = state.value.draft.amount
    amount(if (key.isEmpty()) value.dropLast(1) else value + key)
}

private fun EntryUiState.loaded(row: Transaction): EntryUiState {
    val initial = EntryDraft(
        row.date,
        row.category.type,
        AmountRules.editText(row.amount),
        row.name,
        row.category.id
    )
    return copy(original = row, draft = initial, baseline = initial, panelOpen = true)
}

private fun EntryUiState.saved(
    intent: SaveIntent,
    browsing: YearMonth,
    calendar: LedgerCalendar
): EntryUiState {
    val month = YearMonth.from(draft.date)
    return when (intent) {
        SaveIntent.DELETE -> copy(deleted = true, saving = false)

        SaveIntent.RETURN -> copy(completed = month, saving = false)

        SaveIntent.NEXT -> EntryUiState(
            baseline = EntryDraft(if (followsToday) calendar.today() else draft.date, draft.type),
            followsToday = followsToday,
            categories = categories,
            notice = month.takeIf { it != browsing }
        )
    }
}

private fun EntryUiState.failed(intent: SaveIntent?, error: AppError): EntryUiState {
    val ready = copy(saving = false)
    return when (error) {
        AppError.NO_SPACE, AppError.WRITE_FAILED ->
            ready.copy(retry = intent?.takeUnless { it == SaveIntent.DELETE }, error = error)

        AppError.INVALID_NAME_CHARACTER, AppError.NAME_TOO_LONG, AppError.EMPTY_NAME,
        AppError.INVALID_CATEGORY, AppError.INVALID_AMOUNT, AppError.INVALID_DATE,
        AppError.TRANSACTION_NOT_FOUND, AppError.TRANSACTION_CONFLICT -> ready.copy(error = error)

        else -> ready.copy(fault = error)
    }
}
