package com.asterfall.accountbook.feature.entry

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DateWheelTest {
    private val today = LocalDate.of(2026, 6, 15)

    @Test
    fun keepsLeapDayOnlyInLeapYears() {
        assertEquals(LocalDate.of(2024, 2, 29), clampWheelDate(2024, 2, 29, today))
        assertEquals(LocalDate.of(2025, 2, 28), clampWheelDate(2025, 2, 29, today))
    }

    @Test
    fun shortMonthEndsOnLastValidDay() {
        assertEquals(LocalDate.of(2025, 4, 30), clampWheelDate(2025, 4, 31, today))
    }

    @Test
    fun stopsAtToday() {
        assertEquals(today, clampWheelDate(2026, 6, 16, today))
        assertEquals(today, clampWheelDate(2026, 12, 31, today))
    }

    @Test
    fun stopsAtFirstRecordableDay() {
        assertEquals(LocalDate.of(2000, 1, 1), clampWheelDate(1999, 12, 31, today))
    }
}
