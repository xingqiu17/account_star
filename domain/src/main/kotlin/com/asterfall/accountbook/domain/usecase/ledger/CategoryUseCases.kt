package com.asterfall.accountbook.domain.usecase.ledger

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.CategorySaveResult.Failed
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories

class ReorderCategoriesUseCase(private val repository: CategoryRepository) {
    suspend operator fun invoke(
        handle: LedgerHandle,
        type: TransactionType,
        orderedIds: List<Long>
    ): AppResult<Unit> = if (orderedIds.isEmpty() ||
        orderedIds.distinct().size != orderedIds.size
    ) {
        AppResult.Failure(AppError.INVALID_CATEGORY)
    } else {
        repository.reorder(handle, type, orderedIds)
    }
}

class SaveCategoryUseCase(private val repository: CategoryRepository) {
    // 保持旧调用的 id 参数位置，编辑时可额外指定当前图标的显示模式。
    @Suppress("LongParameterList")
    suspend operator fun invoke(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        id: Long? = null,
        iconDisplayMode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME
    ): CategorySaveResult {
        val valid = NameRules.category(name)
        val mode = CategoryIconKeys.normalizedMode(iconKey, iconDisplayMode)
        val allowed = CategoryIconKeys.isSelectableOrCustom(iconKey) ||
            (id != null && CategoryIconKeys.isFallbackKey(iconKey))
        return when {
            valid is AppResult.Failure -> Failed(valid.error)
            SystemCategories.isReservedName(name) -> Failed(AppError.CATEGORY_DUPLICATE)
            !allowed -> Failed(AppError.INVALID_ICON)
            id != null -> repository.update(handle, id, name, iconKey, mode)
            else -> repository.create(handle, type, name, iconKey, mode)
        }
    }
}

class SetCategoryEnabledUseCase(private val repository: CategoryRepository) {
    suspend operator fun invoke(handle: LedgerHandle, id: Long, enabled: Boolean) =
        repository.setEnabled(handle, id, enabled)
}
