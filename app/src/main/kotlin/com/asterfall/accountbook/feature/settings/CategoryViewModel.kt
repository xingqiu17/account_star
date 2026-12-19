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
    private val enable: SetCategoryEnabledUseCase
) : ViewModel() {
    val items = MutableStateFlow<List<CategoryItem>>(emptyList())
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
