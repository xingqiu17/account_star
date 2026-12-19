package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.database.dao.ExpenseFilterQuery
import com.asterfall.accountbook.domain.model.ExpenseFilter
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseFilterQueryTest {
    @Test
    fun projectionsUseSameBoundPredicatesAndNoEnabledRestriction() {
        val day = LocalDate.of(2026, 1, 31)
        val filter = ExpenseFilter("A%_'", day, day, setOf(1, 2))
        val builder = ExpenseFilterQuery(filter)
        for (query in listOf(builder.rows(), builder.summary(), builder.daily())) {
            assertEquals(5, query.argCount)
            val where = query.sql.substringAfter(" WHERE ")
            assertTrue(where.contains("c.type='EXPENSE'"))
            assertTrue(where.contains("instr(t.normalized_name, ?)"))
            assertTrue(where.contains("t.category_id IN (?, ?)"))
            assertFalse(where.contains("is_enabled"))
            assertFalse(where.contains("%"))
        }
        val many = filter.copy(categoryIds = (1L..1000L).toSet())
        assertEquals(4, ExpenseFilterQuery(many).rows().argCount)
        assertEquals(0, ExpenseFilterQuery(ExpenseFilter()).summary().argCount)
    }
}
