package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.dao.CategoryDao
import com.asterfall.accountbook.data.database.dao.CategoryPosition
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.CategoryTransfers
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CategoryRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.time.Clock
import kotlinx.coroutines.flow.map

class RoomCategoryRepository(
    private val manager: LedgerSessionManager,
    calendar: LedgerCalendar = LedgerCalendar(Clock.systemUTC())
) : CategoryRepository,
    CategoryTransfers by RoomCategoryTransfers(manager, calendar) {
    override fun enabled(handle: LedgerHandle) =
        handle.session.database.categories().enabled().map { rows -> rows.map { it.model() } }

    override fun observeAll(handle: LedgerHandle) =
        handle.session.database.categories().observeAll().map { rows -> rows.map { it.model() } }

    override suspend fun usage(handle: LedgerHandle, categoryId: Long) =
        handle.session.database.categories().usage(categoryId)

    override fun observeAllWithCount(handle: LedgerHandle) =
        handle.session.database.categories().allWithCount().map { rows ->
            rows.map { CategoryItem(it.category.model(), it.total) }
        }

    override suspend fun reorder(
        handle: LedgerHandle,
        type: TransactionType,
        orderedIds: List<Long>
    ) = manager.change(handle) {
        val dao = database.categories()
        val current = dao.ordered(type, enabledOnly = true)
            .filterNot { SystemCategories.isSystemHidden(it.iconKey) }.map { it.id }
        val ids = orderedIds.toList()
        if (ids.isEmpty() || ids.size != current.size || ids.toSet() != current.toSet()) {
            throw Rejected(AppError.INVALID_CATEGORY)
        }
        if (current != ids) {
            dao.writeOrder(ids)
            advance()
        }
    }

    override suspend fun create(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ) = manager.change(handle) {
        val row = CategoryEntity(
            0,
            type,
            name,
            NameRules.normalize(name),
            iconKey,
            false,
            true,
            iconDisplayMode = CategoryIconKeys.normalizedMode(iconKey, iconDisplayMode)
        )
        save(row, creating = true)
    }.outcome()

    override suspend fun rename(handle: LedgerHandle, id: Long, name: String) =
        update(handle, id, name) { it }

    override suspend fun update(
        handle: LedgerHandle,
        id: Long,
        name: String,
        iconKey: String,
        iconDisplayMode: IconDisplayMode
    ) = update(handle, id, name) {
        it.copy(
            iconKey = iconKey,
            iconDisplayMode = CategoryIconKeys.normalizedMode(iconKey, iconDisplayMode)
        )
    }

    // 同一写事务内取原值，兼容改名不会覆盖并发换图。
    private suspend fun update(
        handle: LedgerHandle,
        id: Long,
        name: String,
        changeIcon: (CategoryEntity) -> CategoryEntity
    ) = manager.change(handle) {
        val row = editable(database.categories().find(id))
        val next = changeIcon(row).copy(name = name, normalizedName = NameRules.normalize(name))
        if (next == row) CategorySaveResult.Saved(id) else save(next)
    }.outcome()

    override suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean) =
        manager.change(handle) {
            val dao = database.categories()
            val row = editable(dao.find(id))
            if (row.isEnabled != enabled) {
                if (!enabled && !CategoryRules.mayDisable(dao.enabledCount(row.type))) {
                    throw Rejected(AppError.LAST_ENABLED_CATEGORY)
                }
                val order = if (enabled) dao.nextOrder(row.type, true) else row.sortOrder
                advance(dao.setEnabled(id, enabled, order))
            }
        }
}

private fun editable(row: CategoryEntity?): CategoryEntity {
    if (row == null || SystemCategories.isSystemHidden(row.iconKey)) {
        throw Rejected(AppError.INVALID_CATEGORY)
    }
    return row
}

private fun validateName(name: String) {
    if (SystemCategories.isReservedName(name)) throw Rejected(AppError.CATEGORY_DUPLICATE)
    val valid = NameRules.category(name)
    if (valid is AppResult.Failure) throw Rejected(valid.error)
}

private fun LedgerSession.save(row: CategoryEntity, creating: Boolean = false): CategorySaveResult {
    val key = row.iconKey
    val selectable = key in CategoryIconKeys.selectable ||
        (!creating && CategoryIconKeys.isFallbackKey(key)) ||
        (CategoryIconKeys.isCustomKey(key) && database.customIcons().exists(key))
    if (!selectable) throw Rejected(AppError.INVALID_ICON)
    validateName(row.name)
    val dao = database.categories()
    val match = dao.matching(row.type, row.normalizedName)
    if (match != null && (creating || match.id != row.id)) {
        return CategoryRules.duplicate(match.model())
    }
    val saved = if (creating) {
        categoryIds.insert(this) { id ->
            dao.insert(row.copy(id = id, sortOrder = dao.nextOrder(row.type)))
        }.also { advance() }
    } else {
        advance(dao.update(row))
        row.id
    }
    return CategorySaveResult.Saved(saved)
}

private fun CategoryDao.writeOrder(ids: List<Long>) {
    val affected = updateOrder(ids.mapIndexed { index, id -> CategoryPosition(id, index) })
    if (affected != ids.size) throw Rejected(AppError.WRITE_FAILED)
}

internal fun LedgerSession.insertUndefined(type: TransactionType): Long {
    val dao = database.categories()
    return categoryIds.insert(this) { id ->
        dao.insert(
            CategoryEntity(
                id,
                type,
                SystemCategories.UNDEFINED_NAME,
                SystemCategories.UNDEFINED_NORMALIZED,
                SystemCategories.UNDEFINED_ICON_KEY,
                isPreset = true,
                isEnabled = false,
                sortOrder = dao.nextOrder(type),
                originalIconKey = SystemCategories.UNDEFINED_ICON_KEY
            )
        )
    }
}

private fun CategoryDao.nextOrder(type: TransactionType, enabledOnly: Boolean = false): Int {
    val last = maxOrder(type, enabledOnly) ?: -1
    if (last != Int.MAX_VALUE) return last + 1
    // 合法备份可能已占用最大序号，保持相对顺序压紧后再追加。
    val ids = ordered(type, enabledOnly).map { it.id }
    writeOrder(ids)
    return ids.size
}

private fun AppResult<CategorySaveResult>.outcome() = when (this) {
    is AppResult.Success -> data
    is AppResult.Failure -> CategorySaveResult.Failed(error)
}
