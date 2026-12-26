package com.asterfall.accountbook.feature.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CaptureMappingRepository
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.usecase.ledger.DeleteCaptureMappingUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCaptureMappingUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal data class MappingEditor(
    val item: CaptureMapping?,
    val saving: Boolean = false,
    val error: AppError? = null
)

@HiltViewModel
internal class CaptureMappingViewModel @Inject constructor(
    private val mappings: CaptureMappingRepository,
    private val categories: CategoryRepository,
    private val save: SaveCaptureMappingUseCase,
    private val delete: DeleteCaptureMappingUseCase
) : ViewModel() {
    val type = MutableStateFlow(TransactionType.EXPENSE)
    val rows = MutableStateFlow<List<CaptureMapping>>(emptyList())
    val all = MutableStateFlow<Map<Long, Category>>(emptyMap())
    val editor = MutableStateFlow<MappingEditor?>(null)
    val fault = MutableStateFlow<AppError?>(null)
    private var session: LedgerHandle? = null

    fun attach(handle: LedgerHandle) {
        if (session != null) return
        session = handle
        viewModelScope.launch {
            categories.observeAllWithCount(handle)
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { items -> all.value = items.associate { it.category.id to it.category } }
        }
        viewModelScope.launch {
            type.collectLatest { selected ->
                rows.value = emptyList()
                mappings.observe(handle, selected)
                    .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                    .collect { rows.value = it }
            }
        }
    }

    fun edit(item: CaptureMapping? = null) {
        editor.value = MappingEditor(item)
    }

    fun dismiss() {
        if (editor.value?.saving != true) editor.value = null
    }

    fun submit(source: String, target: String, category: Long?) = write { handle, item ->
        save(handle, CaptureMappingDraft(item?.id, type.value, source, target, category), item)
    }

    fun remove() = write { handle, item -> delete(handle, requireNotNull(item)) }

    private fun write(operation: suspend (LedgerHandle, CaptureMapping?) -> AppResult<*>) {
        val current = editor.value?.takeUnless { it.saving } ?: return
        val handle = session ?: return
        editor.value = current.copy(saving = true, error = null)
        viewModelScope.launch {
            val result = operation(handle, current.item)
            val error = (result as? AppResult.Failure)?.error
            when (error) {
                null -> editor.value = null
                AppError.STALE_SESSION, AppError.LEDGER_UNAVAILABLE -> fault.value = error
                else -> editor.value = current.copy(error = error)
            }
        }
    }
}
