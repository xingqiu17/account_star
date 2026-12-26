package com.asterfall.accountbook.feature.search

import com.asterfall.accountbook.domain.model.ExpenseFilter
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFilterTest {
    @Test
    fun resetIsEnabledForAnySingleCondition() {
        val date = LocalDate.of(2026, 1, 1)
        assertFalse(hasActiveFilter(ExpenseFilter()))
        assertTrue(hasActiveFilter(ExpenseFilter(keyword = "餐")))
        assertTrue(hasActiveFilter(ExpenseFilter(startDate = date)))
        assertTrue(hasActiveFilter(ExpenseFilter(endDate = date)))
        assertTrue(hasActiveFilter(ExpenseFilter(categoryIds = setOf(1L))))
    }
}
