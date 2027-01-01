package com.asterfall.accountbook.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.CategoryUsage
import com.asterfall.accountbook.domain.repository.CustomIconRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SaveCategoryUseCase
import com.asterfall.accountbook.domain.usecase.ledger.SetCategoryEnabledUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal data class CategoryEditor(
    val type: TransactionType,
    val item: Category? = null,
    val usage: CategoryUsage? = null,
    val saving: Boolean = false,
    val duplicate: Long? = null,
    val error: AppError? = null,
    val iconKey: String = item?.iconKey.orEmpty(),
    val mode: IconDisplayMode = item?.iconDisplayMode ?: IconDisplayMode.FOLLOW_THEME
) {
    val transactionCount get() = usage?.count
    val canRestore get() = item != null &&
        (iconKey != item.originalIconKey || mode != item.originalIconDisplayMode)

    fun restored() = copy(
        iconKey = item?.originalIconKey.orEmpty(),
        mode = item?.originalIconDisplayMode ?: IconDisplayMode.FOLLOW_THEME,
        error = null
    )
}

internal fun List<Category>.originalOnlyUsers(key: String) = filter {
    it.originalIconKey == key && it.iconKey != key && !SystemCategories.isSystemHidden(it)
}

private fun Category.afterDeletion(key: String): Category = when {
    iconKey == key && originalIconKey == key -> copy(
        iconKey = CategoryIconKeys.FALLBACK_ICON_KEY,
        originalIconKey = CategoryIconKeys.FALLBACK_ICON_KEY,
        iconDisplayMode = IconDisplayMode.FOLLOW_THEME,
        originalIconDisplayMode = IconDisplayMode.FOLLOW_THEME
    )

    iconKey == key -> copy(iconKey = originalIconKey, iconDisplayMode = originalIconDisplayMode)

    originalIconKey == key -> copy(
        originalIconKey = iconKey,
        originalIconDisplayMode = iconDisplayMode
    )

    else -> this
}

private fun CategoryEditor.afterDeletion(key: String): CategoryEditor {
    val updated = item?.afterDeletion(key)
    return if (iconKey == key) {
        copy(
            item = updated,
            iconKey = updated?.iconKey.orEmpty(),
            mode = updated?.iconDisplayMode ?: IconDisplayMode.FOLLOW_THEME
        )
    } else {
        copy(item = updated)
    }
}

internal fun List<Category>.matchesActive(active: List<Category>) =
    mapTo(mutableSetOf()) { it.id } == active.mapTo(mutableSetOf()) { it.id }

private fun List<Category>.enabledFor(type: TransactionType) = filter {
    it.type == type && it.isEnabled && !SystemCategories.isSystemHidden(it)
}

@HiltViewModel
@Suppress("TooManyFunctions") // 排序、类别保存和图标库操作共享同一编辑草稿与会话。
internal class CategoryViewModel @Inject constructor(
    private val categories: CategoryRepository,
    private val save: SaveCategoryUseCase,
    private val enable: SetCategoryEnabledUseCase,
    private val reorder: ReorderCategoriesUseCase,
    private val icons: CustomIconRepository
) : ViewModel() {
    val items = MutableStateFlow<List<Category>?>(null)
    val library = MutableStateFlow<List<CustomIconEntry>?>(null)
    val iconUsers = MutableStateFlow<Map<String, List<Category>>>(emptyMap())
    val libraryBusy = MutableStateFlow(false)
    val libraryError = MutableStateFlow<AppError?>(null)
    val preview = MutableStateFlow<List<Category>?>(null)
    private var countJob: Job? = null
    val orderError = MutableStateFlow<AppError?>(null)
    private var savingOrder = false
    val editor = MutableStateFlow<CategoryEditor?>(null)
    val fault = MutableStateFlow<AppError?>(null)
    private var session: LedgerHandle? = null

    fun attach(handle: LedgerHandle) {
        if (session != null) return
        session = handle
        viewModelScope.launch {
            icons.observeLibrary(handle)
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { library.value = it }
        }
        viewModelScope.launch {
            categories.observeAll(handle)
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { rows ->
                    val order = preview.value
                    val type = order?.firstOrNull()?.type
                    if (type != null && !order.matchesActive(rows.enabledFor(type))) {
                        preview.value = null
                    }
                    publishItems(rows)
                }
        }
    }

    private fun publishItems(rows: List<Category>) {
        iconUsers.value = rows.filterNot { SystemCategories.isSystemHidden(it) }
            .groupBy { it.iconKey }
        items.value = rows
    }

    fun begin(type: TransactionType, id: Long): Boolean {
        val enabled = items.value.orEmpty().enabledFor(type)
        val valid = !savingOrder && session != null && enabled.any { it.id == id }
        if (valid) preview.value = enabled
        return valid
    }

    fun moveTo(id: Long, targetIndex: Int) {
        val list = preview.value.orEmpty()
        val from = list.indexOfFirst { it.id == id }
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
        val type = list.first().type
        savingOrder = true
        viewModelScope.launch {
            val ids = list.map { it.id }
            when (val result = reorder(handle, type, ids)) {
                is AppResult.Failure -> orderError.value = result.error

                is AppResult.Success -> {
                    // Room 的失效通知可能晚于写事务返回，避免短暂跳回旧顺序。
                    val current = items.value.orEmpty()
                    val byId = current.associateBy { it.id }
                    if (ids.all { byId[it]?.isEnabled == true }) {
                        val ordered = ids.map(byId::getValue).iterator()
                        val moved = ids.toSet()
                        items.value =
                            current.map { if (it.id in moved) ordered.next() else it }
                    }
                }
            }
            preview.value = null
            savingOrder = false
        }
    }

    fun edit(type: TransactionType, item: Category? = null) {
        if (libraryBusy.value || (item != null && SystemCategories.isSystemHidden(item))) return
        countJob?.cancel()
        // 点击回调可能仍持有上一帧的类别对象。
        val latest = item?.let { row -> items.value?.firstOrNull { it.id == row.id } ?: row }
        editor.value = CategoryEditor(type, latest)
        val handle = session
        if (item == null || handle == null) return
        countJob = viewModelScope.launch {
            flow { emit(categories.usage(handle, item.id)) }
                .catch { fault.value = AppError.LEDGER_UNAVAILABLE }
                .collect { usage ->
                    val current = editor.value
                    if (current?.item?.id == item.id) {
                        editor.value = current.copy(usage = usage)
                    }
                }
        }
    }

    fun dismiss() {
        val current = editor.value ?: return
        if (!current.saving) {
            if (current.duplicate == null) countJob?.cancel()
            editor.value = if (current.duplicate != null) current.copy(duplicate = null) else null
        }
    }

    fun submit(name: String) = write { handle, current ->
        save(handle, current.type, name, current.iconKey, current.item?.id, current.mode)
    }

    fun selectIcon(key: String, mode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME) {
        val current = editor.value ?: return
        // 旧帧的点击回调可能晚于删除事务返回。
        val custom = CategoryIconKeys.isCustomKey(key)
        if (custom && library.value.orEmpty().none { it.meta.iconKey == key }) return
        if (!current.saving) {
            editor.value = current.copy(
                iconKey = key,
                mode = CategoryIconKeys.normalizedMode(key, mode),
                error = null
            )
        }
    }

    fun restoreIcon() {
        val current = editor.value ?: return
        if (!current.saving) editor.value = current.restored()
    }

    fun invalidIcon() {
        val current = editor.value
        if (current == null) {
            libraryError.value = AppError.INVALID_ICON_FILE
        } else {
            editor.value = current.copy(error = AppError.INVALID_ICON_FILE)
        }
    }

    fun importIcon(
        bytes: ByteArray,
        default: IconDisplayMode,
        selected: IconDisplayMode,
        onImported: () -> Unit = {}
    ) = changeLibrary({ icons.importIcon(it, bytes, default) }) { draft, meta ->
        onImported()
        draft?.copy(iconKey = meta.iconKey, mode = selected)
    }

    fun deleteIcon(entry: CustomIconEntry) {
        val key = entry.meta.iconKey
        changeLibrary({ icons.deleteIcon(it, key) }) { draft, _ ->
            items.value?.let { rows -> publishItems(rows.map { it.afterDeletion(key) }) }
            val users = iconUsers.value
            library.value = library.value?.filterNot { it.meta.iconKey == key }?.map {
                it.copy(inUse = it.meta.iconKey in users)
            }
            draft?.afterDeletion(key)
        }
    }

    private fun <T> changeLibrary(
        change: suspend (LedgerHandle) -> AppResult<T>,
        success: (CategoryEditor?, T) -> CategoryEditor?
    ) {
        val handle = session ?: return
        val draft = editor.value?.copy(error = null)
        if (draft?.saving == true || libraryBusy.value) return
        libraryBusy.value = true
        libraryError.value = null
        editor.value = draft?.copy(saving = true)
        viewModelScope.launch {
            val next = when (val result = change(handle)) {
                is AppResult.Success -> success(draft, result.data)

                is AppResult.Failure -> if (draft != null) {
                    failure(draft, result.error)
                } else {
                    libraryError.value = result.error
                    null
                }
            }
            if (draft != null) {
                editor.value =
                    next?.copy(usage = editor.value?.usage)
            }
            libraryBusy.value = false
        }
    }

    fun remove(targetId: Long?) = write { handle, current ->
        val source = requireNotNull(current.item)
        val count = requireNotNull(current.transactionCount)
        when (val result = categories.removeCategory(handle, source, count, targetId)) {
            is AppResult.Success -> {
                items.value?.let { rows -> publishItems(rows.filterNot { it.id == source.id }) }
                CategorySaveResult.Saved(source.id)
            }

            is AppResult.Failure -> CategorySaveResult.Failed(result.error)
        }
    }

    fun setEnabled(enabled: Boolean) = write { handle, current ->
        val id = current.duplicate ?: requireNotNull(current.item).id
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
            val result = operation(requireNotNull(session), current)
            val latest = current.copy(usage = editor.value?.usage)
            editor.value = when (result) {
                is CategorySaveResult.Saved -> null

                is CategorySaveResult.DuplicateDisabled -> latest.copy(
                    duplicate = result.existingId
                )

                is CategorySaveResult.Failed -> failure(latest, result.error)
            }
            if (editor.value == null) countJob?.cancel()
        }
    }

    private fun failure(current: CategoryEditor, error: AppError): CategoryEditor? = when (error) {
        AppError.NAME_TOO_LONG, AppError.EMPTY_NAME, AppError.INVALID_NAME_CHARACTER,
        AppError.INVALID_ICON, AppError.CATEGORY_DUPLICATE, AppError.LAST_ENABLED_CATEGORY,
        AppError.ICON_IN_USE, AppError.ICON_LIMIT_REACHED, AppError.INVALID_ICON_FILE,
        AppError.CATEGORY_MAPPED, AppError.TRANSACTION_CONFLICT,
        AppError.INVALID_CATEGORY, AppError.WRITE_FAILED, AppError.NO_SPACE ->
            current.copy(duplicate = null, error = error)

        else -> {
            fault.value = error
            null
        }
    }
}
