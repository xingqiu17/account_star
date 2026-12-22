package com.asterfall.accountbook.feature.ledger

import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerPullSwitchTest {
    private val month = YearMonth.of(2026, 1)
    private val current = month.plusMonths(1)
    private val short = PullEdges(true, true, true, true, true, false)
    private val pull = LedgerPullSwitch(month, current, 96f)
    private val touch = MonthTouch(pull)

    @Test
    fun diagonalSwipeLocksHorizontalBeforeListCanPull() {
        touch.begin()
        assertFalse(touch.move(-2f, -1f, 8f))
        assertTrue(touch.move(-240f, -120f, 8f))
        assertEquals(1, horizontalSwipeDirection(-240f, -120f, 72f))
        assertTrue(touch.move(-240f, -300f, 8f))
        assertEquals(0f, touch.drag(-120f, short, 0))
        assertNull(touch.end(short, 100))
    }

    @Test
    fun scrollingWithoutVerticalTouchCannotStartPull() {
        assertEquals(0f, touch.drag(-120f, short, 0))
        touch.begin()
        assertEquals(0f, touch.drag(120f, short, 10))
        assertEquals(0f, touch.distance)
    }

    @Test
    fun interruptedTouchClearsDistanceAndTimerWithoutSwitching() {
        touch.begin()
        touch.move(0f, 120f, 8f)
        touch.drag(120f, short, 0)
        touch.cancel()
        assertEquals(0f, touch.distance)
        assertNull(touch.end(short, 100))
        assertEquals(0f, touch.drag(-120f, short, 200))
        touch.begin()
        touch.move(0f, -120f, 8f)
        touch.drag(-120f, short, 3000)
        assertEquals(month.minusMonths(1), touch.end(short, 3100))
    }

    @Test
    fun onlyTouchEndSelectsMonthAndFlingIsConsumedOnce() {
        touch.begin()
        touch.move(0f, 20f, 8f)
        assertFalse(touch.move(-240f, 120f, 8f))
        touch.drag(120f, short, 0)
        assertFalse(touch.consumeFling())
        assertEquals(current, touch.end(short, 100))
        touch.cancel()
        assertTrue(touch.consumeFling())
        assertFalse(touch.consumeFling())
        assertNull(touch.end(short, 101))
    }

    @Test
    fun shortAndEmptyMonthsSupportBothDirectionsAtInclusiveLimits() {
        for (edges in listOf(short, short.copy(endReached = false, empty = true))) {
            pull.pull(-40f, edges, 5000)
            pull.pull(-56f, edges, 5999)
            assertEquals(month.minusMonths(1), pull.release(edges, 6000))
            pull.pull(96f, edges, 7000)
            assertEquals(current, pull.release(edges, 8000))
            assertNull(pull.release(edges, 8000))
        }
    }

    @Test
    fun scrollingOrIncompletePagesDoNotStartBottomTimer() {
        for (edges in listOf(
            short.copy(atBottom = false),
            short.copy(refreshReady = false, empty = true),
            short.copy(appendReady = false),
            short.copy(appendReady = false, empty = true),
            short.copy(endReached = false)
        )) {
            assertEquals(0f, pull.pull(-120f, edges, 0))
        }
        pull.pull(-100f, short, 5000)
        assertEquals(month.minusMonths(1), pull.release(short, 5500))
        pull.pull(-100f, short, 6000)
        assertNull(pull.release(short.copy(appendReady = false), 6100))
    }

    @Test
    fun topRequiresStartOfHistoricalMonthButNotEndOfPagination() {
        assertEquals(0f, pull.pull(120f, short.copy(atTop = false), 0))
        val top = short.copy(atBottom = false, appendReady = false, endReached = false)
        pull.pull(120f, top, 10)
        assertEquals(current, pull.release(top, 20))
        val latest = LedgerPullSwitch(current, current, 96f)
        assertEquals(0f, latest.pull(120f, short, 0))
        val earliest = LedgerPullSwitch(YearMonth.of(2000, 1), current, 96f)
        assertEquals(0f, earliest.pull(-120f, short, 0))
    }

    @Test
    fun partialRetractionDoesNotRestartTimerOrKeepPeakDistance() {
        for (sign in listOf(1f, -1f)) {
            pull.pull(sign * 150, short, 0)
            pull.retract(-sign * 20)
            pull.pull(sign, short, 900)
            assertNull(pull.release(short, 1001))
            pull.pull(sign * 100, short, 2000)
            pull.retract(-sign * 5)
            assertNull(pull.release(short, 2100))
        }
    }

    @Test
    fun reversingThroughZeroReturnsRemainderAndStartsNewTimer() {
        pull.pull(120f, short, 0)
        assertEquals(-120f, pull.retract(-140f))
        assertEquals(0f, pull.distance)
        pull.pull(-100f, short, 2000)
        assertEquals(month.minusMonths(1), pull.release(short, 2200))
    }
}
