package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryMaintenanceTest {
    @Test
    fun duplicateAndLastEnabledAreDistinct() {
        val item = Category(1, TransactionType.INCOME, "测试", "meal", false, true)
        assertEquals(
            CategorySaveResult.Failed(AppError.CATEGORY_DUPLICATE),
            CategoryRules.duplicate(item)
        )
        assertEquals(
            CategorySaveResult.DuplicateDisabled(1),
            CategoryRules.duplicate(item.copy(isEnabled = false))
        )
        assertFalse(CategoryRules.mayDisable(1))
        assertTrue(CategoryRules.mayDisable(2))
    }

    @Test
    fun hiddenIdentityUsesIconAndReservesNormalizedName() {
        val hidden = Category(40, TransactionType.EXPENSE, "未定义", "undefined", true, false)
        assertTrue(SystemCategories.isSystemHidden(hidden))
        assertFalse(SystemCategories.isSystemHidden(hidden.copy(iconKey = "meal")))
        assertTrue(SystemCategories.isReservedName(" 未定义 "))
        assertFalse(SystemCategories.isReservedName("未定义项"))
        assertEquals(setOf("undefined"), CategoryIconKeys.system)
        assertFalse("undefined" in CategoryIconKeys.selectable)
    }

    @Test
    fun categoryNamesCountCodePointsAndKeysAreDistinct() {
        assertEquals(39, CategoryIconKeys.selectable.size)
        assertEquals(41, CategoryIconKeys.all.size)
        assertFalse("fallback" in CategoryIconKeys.selectable)
        assertFalse(SystemCategories.isSystemHidden("fallback"))
        assertTrue(NameRules.category("🍜".repeat(20)) is AppResult.Success)
        assertEquals(
            AppResult.Failure(AppError.NAME_TOO_LONG),
            NameRules.category("🍜".repeat(21))
        )
    }
}
