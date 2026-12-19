package com.asterfall.accountbook.domain.rule

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerCalendarTest {
    @Test
    fun beijingMidnightChangesTheDefaultButNotTheSelectedDate() {
        val before = Instant.parse("2026-12-31T15:59:59Z")
        val calendar = LedgerCalendar(Clock.fixed(before, ZoneOffset.UTC))
        val selected = calendar.today()
        assertEquals(LocalDate.parse("2026-12-31"), selected)
        val tomorrow = selected.plusDays(1)
        assertFalse(calendar.canRecord(tomorrow))
        val after = LedgerCalendar(Clock.fixed(before.plusSeconds(1), ZoneOffset.ofHours(-5)))
        assertEquals(LocalDate.parse("2027-01-01"), after.today())
        assertTrue(after.canRecord(selected))
        assertTrue(after.canRecord(tomorrow))
        assertEquals(before.toEpochMilli(), calendar.nowMillis())
    }

    @Test
    fun firstAllowedMonthAndLeapDayUseInclusiveStartAndExclusiveEnd() {
        val calendar =
            LedgerCalendar(Clock.fixed(Instant.parse("2026-12-18T16:00:00Z"), ZoneOffset.UTC))
        assertFalse(calendar.canRecord(LocalDate.parse("1999-12-31")))
        assertTrue(calendar.canRecord(LocalDate.parse("2000-01-01")))
        assertTrue(calendar.canRecord(LocalDate.parse("2000-02-29")))
        assertFalse(calendar.canBrowse(YearMonth.parse("1999-12")))
        assertTrue(calendar.canBrowse(YearMonth.parse("2000-01")))
        assertTrue(calendar.canBrowse(YearMonth.parse("2026-12")))
        assertFalse(calendar.canBrowse(YearMonth.parse("2027-01")))
        val leapMonth = MonthRange(YearMonth.parse("2000-02"))
        assertEquals(LocalDate.parse("2000-02-01"), leapMonth.start)
        assertEquals(LocalDate.parse("2000-03-01"), leapMonth.endExclusive)
        assertEquals(
            LocalDate.parse("2027-01-01"),
            MonthRange(YearMonth.parse("2026-12")).endExclusive
        )
    }
}
