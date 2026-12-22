package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CategoryRules
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import kotlinx.coroutines.flow.map

class RoomCategoryRepository(private val manager: LedgerSessionManager) : CategoryRepository {
    override fun enabled(handle: LedgerHandle) =
        handle.session.database.categories().enabled().map { rows -> rows.map { it.model() } }

    override fun observeAllWithCount(handle: LedgerHandle) =
        handle.session.database.categories().allWithCount().map { rows ->
            rows.map { CategoryItem(it.category.model(), it.total) }
        }

    override suspend fun create(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String
    ) = manager.change(handle) {
        if (iconKey !in CategoryIconKeys.selectable) throw Rejected(AppError.INVALID_ICON)
        if (SystemCategories.isReservedName(name)) throw Rejected(AppError.CATEGORY_DUPLICATE)
        val row = CategoryEntity(0, type, name, NameRules.normalize(name), iconKey, false, true)
        save(row, creating = true)
    }.outcome()

    override suspend fun rename(handle: LedgerHandle, id: Long, name: String) =
        manager.change(handle) {
            val row = editable(database.categories().find(id))
            if (SystemCategories.isReservedName(name)) throw Rejected(AppError.CATEGORY_DUPLICATE)
            if (name == row.name) {
                CategorySaveResult.Saved(id)
            } else {
                save(row.copy(name = name, normalizedName = NameRules.normalize(name)))
            }
        }.outcome()

    private fun editable(row: CategoryEntity?): CategoryEntity {
        if (row == null || SystemCategories.isSystemHidden(row.iconKey)) {
            throw Rejected(AppError.INVALID_CATEGORY)
        }
        return row
    }

    private fun LedgerSession.save(
        row: CategoryEntity,
        creating: Boolean = false
    ): CategorySaveResult {
        val valid = NameRules.category(row.name)
        if (valid is AppResult.Failure) throw Rejected(valid.error)
        val dao = database.categories()
        val match = dao.matching(row.type, row.normalizedName)
        if (match != null && (creating || match.id != row.id)) {
            return CategoryRules.duplicate(match.model())
        }
        val saved = if (creating) {
            categoryIds.insert(this) { id ->
                dao.insert(if (id == 0L) row else row.copy(id = id))
            }.also { advance() }
        } else {
            advance(dao.rename(row.id, row.name, row.normalizedName))
            row.id
        }
        return CategorySaveResult.Saved(saved)
    }

    override suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean) =
        manager.change(handle) {
            val dao = database.categories()
            val row = editable(dao.find(id))
            if (row.isEnabled != enabled) {
                if (!enabled && !CategoryRules.mayDisable(dao.enabledCount(row.type))) {
                    throw Rejected(AppError.LAST_ENABLED_CATEGORY)
                }
                advance(dao.setEnabled(id, enabled))
            }
        }
}

private fun AppResult<CategorySaveResult>.outcome() = when (this) {
    is AppResult.Success -> data
    is AppResult.Failure -> CategorySaveResult.Failed(error)
}
