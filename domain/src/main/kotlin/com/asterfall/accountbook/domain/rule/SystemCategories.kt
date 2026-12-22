package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys

object SystemCategories {
    const val UNDEFINED_NAME = "未定义"
    const val UNDEFINED_ICON_KEY = "undefined"
    val UNDEFINED_NORMALIZED = NameRules.normalize(UNDEFINED_NAME)

    fun isSystemHidden(category: Category) = isSystemHidden(category.iconKey)

    fun isSystemHidden(iconKey: String) = iconKey in CategoryIconKeys.system

    fun isReservedName(raw: String) = NameRules.normalize(raw) == UNDEFINED_NORMALIZED
}
