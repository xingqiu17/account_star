package com.asterfall.accountbook.feature.ledger

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DayRangesTest {
    @Test
    fun appendExtendsLastDayWithoutAnotherHeader() {
        val today = LocalDate.of(2026, 12, 19)
        val rows = List(80) { today } + List(45) { today.minusDays(1) } + today.minusDays(2)
        assertEquals(emptyList<IntRange>(), dayRanges(0, rows::get))
        assertEquals(listOf(0..59), dayRanges(60, rows::get))
        assertEquals(listOf(0..79, 80..119), dayRanges(120, rows::get))
        assertEquals(listOf(0..79, 80..124, 125..125), dayRanges(rows.size, rows::get))
    }
}
