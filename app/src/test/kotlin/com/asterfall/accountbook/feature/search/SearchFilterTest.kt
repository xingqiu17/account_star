package com.asterfall.accountbook.feature.search

import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import java.io.File
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFilterTest {
    private val today = LocalDate.of(2026, 6, 7)
    private val formatter = run {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val xml = parser.parse(File("src/main/res/values/expense_strings.xml"))
        val nodes = xml.getElementsByTagName("string")
        val values = (0 until nodes.length).associate { index ->
            val node = nodes.item(index)
            val name = node.attributes.getNamedItem("name").nodeValue
            R.string::class.java.getField(name).getInt(null) to node.textContent
        }
        DateChipFormatter(values::getValue)
    }

    @Test
    fun dateChipUsesCurrentYearAndFullSpokenDates() {
        assertEquals(DateChip("日期", "日期"), formatter.formatDateChip(null, null, today))
        assertEquals(DateChip("06-07", "2026-06-07"), formatter.formatDateChip(today, today, today))
        assertEquals(
            DateChip("06-01 ~ 06-07", "2026-06-01 至 2026-06-07"),
            formatter.formatDateChip(today.withDayOfMonth(1), today, today)
        )
    }

    @Test
    fun earlierYearKeepsYearOnceAndSupportsFirstDate() {
        val first = LocalDate.of(2000, 1, 1)
        assertEquals(
            DateChip("2000.01.01", "2000-01-01"),
            formatter.formatDateChip(first, first, today)
        )
        assertEquals(
            DateChip("2000.01.01~02.29", "2000-01-01 至 2000-02-29"),
            formatter.formatDateChip(first, first.plusDays(59), today)
        )
    }

    @Test
    fun onlyShortenYearsWithinSameCentury() {
        val first = LocalDate.of(2000, 1, 1)
        assertEquals(
            DateChip("00.01.01~26.06.07", "2000-01-01 至 2026-06-07"),
            formatter.formatDateChip(first, today, today)
        )
        val next = LocalDate.of(2100, 1, 1)
        assertEquals(
            DateChip("2099.12.31~2100.01.01", "2099-12-31 至 2100-01-01"),
            formatter.formatDateChip(next.minusDays(1), next, next)
        )
    }

    @Test
    fun openRangesDescribeEndpoint() {
        assertEquals(
            DateChip("06-07 起", "2026-06-07 起"),
            formatter.formatDateChip(today, null, today)
        )
        assertEquals(
            DateChip("至 2025.06.07", "至 2025-06-07"),
            formatter.formatDateChip(null, today.minusYears(1), today)
        )
    }

    @Test
    fun scrollFiltersOnlyBelowHeightAndScaleBreakpoints() {
        assertTrue(scrollFilters(239.dp, 1f))
        assertFalse(scrollFilters(240.dp, 1.2f))
        assertTrue(scrollFilters(240.dp, 1.21f))
        assertTrue(scrollFilters(319.dp, 2f))
        assertFalse(scrollFilters(320.dp, 2f))
    }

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
