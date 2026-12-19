package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.result.AppError

object CategoryRules {
    fun mayDisable(enabledCount: Int) = enabledCount > 1

    fun duplicate(category: Category) = if (category.isEnabled) {
        CategorySaveResult.Failed(AppError.CATEGORY_DUPLICATE)
    } else {
        CategorySaveResult.DuplicateDisabled(category.id)
    }

    fun canSelect(category: Category?, type: TransactionType): Boolean =
        category?.isEnabled == true && category.type == type

    // 分别检查两种收支方向，不能用全局启用数量替代。
    fun hasBothTypes(categories: List<Category>): Boolean =
        TransactionType.entries.all { type -> categories.any { canSelect(it, type) } }
}
