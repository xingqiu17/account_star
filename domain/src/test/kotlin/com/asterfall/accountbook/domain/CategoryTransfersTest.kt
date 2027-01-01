package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.acceptsTransferFrom
import com.asterfall.accountbook.domain.repository.removalError
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.SystemCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryTransfersTest {
    private val source = Category(1, TransactionType.EXPENSE, "甲", "food", false, true)
    private val target = source.copy(id = 2, name = "乙")
    private val hidden = source.copy(
        iconKey = SystemCategories.UNDEFINED_ICON_KEY,
        isEnabled = false
    )

    @Test
    fun onlyActiveSameTypeTargetsCanReceiveDisabledOrHiddenSources() {
        assertTrue(target.acceptsTransferFrom(hidden))
        assertTrue(target.acceptsTransferFrom(source.copy(isEnabled = false)))
        assertFalse(target.copy(type = TransactionType.INCOME).acceptsTransferFrom(source))
        assertFalse(target.copy(isEnabled = false).acceptsTransferFrom(source))
        assertFalse(source.acceptsTransferFrom(source))
        assertFalse(hidden.copy(isEnabled = true).acceptsTransferFrom(target))
    }

    @Test
    fun protectsMappingsPresetsAndLastActiveCategory() {
        assertNull(source.removalError(2, false))
        assertNull(source.copy(isEnabled = false).removalError(1, false))
        assertEquals(AppError.LAST_ENABLED_CATEGORY, source.removalError(1, false))
        assertEquals(AppError.INVALID_CATEGORY, source.copy(isPreset = true).removalError(2, false))
        assertEquals(AppError.INVALID_CATEGORY, hidden.removalError(2, false))
        assertEquals(AppError.CATEGORY_MAPPED, source.removalError(2, true))
    }
}
