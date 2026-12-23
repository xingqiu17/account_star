package com.asterfall.accountbook.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SetCategoryEnabledUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

internal data class CategoryEditor(
    val type: TransactionType,
    val item: CategoryItem? = null,
    val saving: Boolean = false,
    val duplicate: Long? = null,
    val error: AppError? = null
)

@HiltViewModel
internal class CategoryViewModel @Inject constructor(
    private val categories: CategoryRepository,
    private val save: SaveCategoryUseCase,
    private val enable: SetCategoryEnabledUseCase,
    private val reorder: ReorderCategoriesUseCase
) : ViewModel() {
    val items = MutableStateFlow<List<CategoryItem>>(emptyList())
    val preview = MutableStateFlow<List<CategoryItem>?>(null)
    val orderError = MutableStateFlow<AppError?>(null)
    private var savingOrder = false
    val editor = MutableStateFlow<CategoryEditor?>(null)
    val fault = MutableStateFlow<AppError?>(null)
    private var session: LedgerHandle? = null

    fun attach(handle: LedgerHandle) {
        if (session != null) return
        session = handle
        viewModelScope.launch {
            categories.observeAllWithCount(handle)
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { items.value = it }
        }
    }

    fun begin(type: TransactionType, id: Long): Boolean {
        val enabled = items.value.filter {
            it.category.type == type && it.category.isEnabled &&
                !SystemCategories.isSystemHidden(it.category)
        }
        val valid = !savingOrder && session != null && enabled.any { it.category.id == id }
        if (valid) preview.value = enabled
        return valid
    }

    fun moveTo(id: Long, targetIndex: Int) {
        val list = preview.value.orEmpty()
        val from = list.indexOfFirst { it.category.id == id }
        if (savingOrder || from < 0) return
        if (targetIndex !in list.indices || from == targetIndex) return
        preview.value = list.toMutableList().apply { add(targetIndex, removeAt(from)) }
    }

    fun finish(commit: Boolean) {
        val list = preview.value ?: return
        if (savingOrder || !commit) {
            if (!savingOrder) preview.value = null
            return
        }
        val handle = requireNotNull(session)
        val type = list.first().category.type
        savingOrder = true
        viewModelScope.launch {
            val ids = list.map { it.category.id }
            when (val result = reorder(handle, type, ids)) {
                is AppResult.Failure -> orderError.value = result.error

                is AppResult.Success -> {
                    // Room 的失效通知可能晚于写事务返回，避免短暂跳回旧顺序。
                    val current = items.value
                    val byId = current.associateBy { it.category.id }
                    if (ids.all { byId[it]?.category?.isEnabled == true }) {
                        val ordered = ids.map(byId::getValue).iterator()
                        val moved = ids.toSet()
                        items.value =
                            current.map { if (it.category.id in moved) ordered.next() else it }
                    }
                }
            }
            preview.value = null
            savingOrder = false
        }
    }

    fun edit(type: TransactionType, item: CategoryItem? = null) {
        editor.value = CategoryEditor(type, item)
    }

    fun dismiss() {
        val current = editor.value ?: return
        if (!current.saving) {
            editor.value = if (current.duplicate != null) current.copy(duplicate = null) else null
        }
    }

    fun submit(name: String, icon: String) = write { handle, current ->
        save(handle, current.type, name, icon, current.item?.category?.id)
    }

    fun setEnabled(enabled: Boolean) = write { handle, current ->
        val id = current.duplicate ?: requireNotNull(current.item).category.id
        when (val result = enable(handle, id, enabled)) {
            is AppResult.Success -> CategorySaveResult.Saved(id)
            is AppResult.Failure -> CategorySaveResult.Failed(result.error)
        }
    }

    private fun write(operation: suspend (LedgerHandle, CategoryEditor) -> CategorySaveResult) {
        val current = editor.value ?: return
        if (current.saving) return
        editor.value = current.copy(saving = true, error = null, duplicate = null)
        viewModelScope.launch {
            editor.value = when (val result = operation(requireNotNull(session), current)) {
                is CategorySaveResult.Saved -> null

                is CategorySaveResult.DuplicateDisabled -> current.copy(
                    duplicate = result.existingId
                )

                is CategorySaveResult.Failed -> failure(current, result.error)
            }
        }
    }

    private fun failure(current: CategoryEditor, error: AppError): CategoryEditor? = when (error) {
        AppError.NAME_TOO_LONG, AppError.EMPTY_NAME, AppError.INVALID_NAME_CHARACTER,
        AppError.INVALID_ICON, AppError.CATEGORY_DUPLICATE, AppError.LAST_ENABLED_CATEGORY,
        AppError.INVALID_CATEGORY, AppError.WRITE_FAILED, AppError.NO_SPACE ->
            current.copy(duplicate = null, error = error)

        else -> {
            fault.value = error
            null
        }
    }
}
