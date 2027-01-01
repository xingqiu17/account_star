package com.asterfall.accountbook.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameGroup
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.repository.acceptsTransferFrom
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.NameRules
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal data class TransferFilter(
    val type: TransactionType = TransactionType.EXPENSE,
    val keyword: String = "",
    val categoryId: Long? = null
)

internal class TransferList(
    val filter: TransferFilter,
    val categories: Map<Long, Category>,
    val visible: List<NameGroup>,
    val byName: Map<String, List<NameGroup>>
)

internal data class TransferDraft(
    val source: Category,
    val row: NameGroup,
    val matches: List<NameGroup>,
    val targets: List<Category>,
    val saving: Boolean = false,
    val error: AppError? = null
) {
    fun scope(all: Boolean) = if (all) matches else listOf(row)
}

private class TransferIndex(val rows: List<NameGroup>) {
    val byName = rows.groupBy { it.normalizedName }
}

private fun transferList(
    groups: TransferIndex,
    categories: List<Category>,
    filter: TransferFilter
): TransferList {
    val options = categories.filter { it.type == filter.type }.associateBy { it.id }
    val query = NameRules.normalize(filter.keyword)
    val rows = groups.rows.filter {
        it.categoryId in options &&
            (filter.categoryId == null || it.categoryId == filter.categoryId) &&
            query in it.normalizedName
    }
    return TransferList(filter, options, rows, groups.byName)
}

@HiltViewModel
internal class CategoryTransferViewModel @Inject constructor(
    private val repository: CategoryRepository
) : ViewModel() {
    val filter = MutableStateFlow(TransferFilter())
    val results = MutableStateFlow<TransferList?>(null)
    val draft = MutableStateFlow<TransferDraft?>(null)
    val fault = MutableStateFlow<AppError?>(null)
    val moved = MutableStateFlow<Int?>(null)
    private var session: LedgerHandle? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attach(handle: LedgerHandle) {
        if (session != null) return
        session = handle
        viewModelScope.launch {
            filter.map { it.type }.distinctUntilChanged().flatMapLatest { type ->
                val groups = repository.nameGroups(handle, type).map { TransferIndex(it) }
                combine(groups, repository.observeAll(handle), filter) { names, categories, query ->
                    if (query.type == type) transferList(names, categories, query) else null
                }
            }.flowOn(Dispatchers.Default)
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { results.value = it }
        }
    }

    fun select(row: NameGroup) {
        val list = results.value
        val source = list?.categories?.get(row.categoryId)
        val matches = list?.byName?.get(row.normalizedName).orEmpty()
        if (source == null || row !in matches) return
        if (draft.value != null || list.filter != filter.value) return
        val targets = list.categories.values.filter { it.acceptsTransferFrom(source) }
        draft.value = TransferDraft(source, row, matches, targets)
    }

    fun dismiss() {
        if (draft.value?.saving != true) draft.value = null
    }

    fun submit(all: Boolean, target: Long) {
        val current = draft.value ?: return
        if (current.saving || current.targets.none { it.id == target }) return
        val scope = current.scope(all)
        val request = NameTransfer(current.source, target, current.row.normalizedName, all, scope)
        draft.value = current.copy(saving = true)
        viewModelScope.launch {
            when (val result = repository.transfer(requireNotNull(session), request)) {
                is AppResult.Success -> {
                    draft.value = null
                    moved.value = scope.filterNot { it.categoryId == target }.sumOf { it.count }
                }

                is AppResult.Failure -> when (result.error) {
                    AppError.INVALID_CATEGORY, AppError.TRANSACTION_CONFLICT, AppError.WRITE_FAILED,
                    AppError.NO_SPACE -> draft.value = current.copy(error = result.error)

                    else -> fault.value = result.error
                }
            }
        }
    }
}
