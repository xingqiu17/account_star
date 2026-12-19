package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType

object CategoryRules {
    fun canSelect(category: Category?, type: TransactionType): Boolean =
        category?.isEnabled == true && category.type == type

    // 分别检查两种收支方向，不能用全局启用数量替代。
    fun hasBothTypes(categories: List<Category>): Boolean =
        TransactionType.entries.all { type -> categories.any { canSelect(it, type) } }
}
