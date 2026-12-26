package com.asterfall.accountbook.feature.chart

import com.asterfall.accountbook.feature.chart.TrendGesture.Companion.resolve as trendGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartInteractionTest {
    @Test
    fun eachPageChecksOnlyItsOwnTotal() {
        assertTrue(chartPageEmpty(0, 0, 1))
        assertFalse(chartPageEmpty(1, 0, 1))
        assertFalse(chartPageEmpty(0, 1, 0))
        assertTrue(chartPageEmpty(1, 1, 0))
        assertTrue(chartPageEmpty(0, 0, 0))
        assertTrue(chartPageEmpty(1, 0, 0))
    }

    @Test
    fun waitForReleaseOrMovementBeyondSlop() {
        assertEquals(TrendGesture.PENDING, trendGesture(0f, 0f, 5f))
        assertEquals(TrendGesture.PENDING, trendGesture(-4f, 3f, 5f))
        assertEquals(TrendGesture.PENDING, trendGesture(5f, 0f, 5f))
    }

    @Test
    fun onlyPredominantlyHorizontalDragsSelectDays() {
        assertEquals(TrendGesture.SELECT, trendGesture(-6f, 5f, 5f))
        assertEquals(TrendGesture.SELECT, trendGesture(6f, -5f, 5f))
        assertEquals(TrendGesture.SCROLL, trendGesture(-6f, 6f, 5f))
        assertEquals(TrendGesture.SCROLL, trendGesture(5f, -6f, 5f))
    }
}
