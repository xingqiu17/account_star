package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType.EXPENSE
import com.asterfall.accountbook.domain.model.TransactionType.INCOME
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryRulesTest {
    private val expense = Category(1, EXPENSE, "礼金", "gift", isPreset = true, isEnabled = true)
    private val income = Category(2, INCOME, "礼金", "bonus", isPreset = true, isEnabled = true)

    @Test
    fun bothDirectionsRequireAnEnabledCategory() {
        assertTrue(CategoryRules.hasBothTypes(listOf(expense, income)))
        assertFalse(CategoryRules.hasBothTypes(listOf(expense, expense.copy(id = 3))))
        assertFalse(CategoryRules.hasBothTypes(listOf(expense.copy(isEnabled = false), income)))
        assertFalse(CategoryRules.hasBothTypes(emptyList()))
        assertTrue(CategoryRules.canSelect(expense, EXPENSE))
        assertFalse(CategoryRules.canSelect(expense, INCOME))
        assertFalse(CategoryRules.canSelect(null, INCOME))
        assertFalse(CategoryRules.canSelect(income.copy(isEnabled = false), INCOME))
    }

    @Test
    fun disabledHistoryStillGetsItsDirectionFromTheCategory() {
        val entry = Transaction(
            id = 1,
            category = income.copy(isEnabled = false),
            name = "礼金",
            amount = Money(100),
            date = LocalDate.parse("2026-12-19"),
            createdAt = 1,
            updatedAt = 1
        )
        assertTrue(entry.category.type == INCOME)
        assertFalse(CategoryRules.canSelect(entry.category, INCOME))
    }
}
