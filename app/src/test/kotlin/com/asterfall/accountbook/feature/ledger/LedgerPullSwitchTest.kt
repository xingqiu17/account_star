package com.asterfall.accountbook.feature.ledger

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.Velocity
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LedgerPullSwitchTest {
    private val month = YearMonth.of(2026, 1)
    private val current = month.plusMonths(1)
    private val short = PullEdges(true, true, true, true, true, false)
    private val pull = LedgerPullSwitch(month, current, PULL_THRESHOLD.value)
    private val touch = NestedScrollSource.UserInput
    private val finger = PointerId(1L)
    private val speed = Velocity(0f, 800f)
    private var blocked = false
    private val gesture = MonthGesture(pull, { blocked }) { short }
    private val switches = mutableListOf<Pair<YearMonth, Float>>()

    private fun drag(distance: Float) {
        gesture.begin()
        gesture.onPostScroll(Offset.Zero, Offset(0f, distance), touch)
    }

    private fun up(deltaY: Float = 0f, consumed: Boolean = false) {
        val change = PointerInputChange(
            id = finger,
            uptimeMillis = 2L,
            position = Offset(0f, deltaY),
            pressed = false,
            previousUptimeMillis = 1L,
            previousPosition = Offset.Zero,
            previousPressed = true,
            isInitiallyConsumed = consumed
        )
        gesture.track(finger, change) { target, distance -> switches.add(target to distance) }
    }

    @Test
    fun shortAndEmptyMonthsSwitchAt136RegardlessOfHoldDuration() = runTest {
        for (edges in listOf(short, short.copy(endReached = false, empty = true))) {
            pull.pull(-40f, edges)
            delay(5000)
            pull.pull(-96f, edges)
            assertEquals(month.minusMonths(1), pull.release(edges))
            pull.pull(136f, edges)
            delay(5000)
            assertEquals(current, pull.release(edges))
            assertNull(pull.release(edges))
        }
    }

    @Test
    fun bottomRequiresCompletePagesAtStartAndRelease() {
        for (edges in listOf(
            short.copy(atBottom = false),
            short.copy(refreshReady = false, empty = true),
            short.copy(appendReady = false),
            short.copy(appendReady = false, empty = true),
            short.copy(endReached = false)
        )) {
            assertEquals(0f, pull.pull(-150f, edges))
            pull.pull(-150f, short)
            assertNull(pull.release(edges))
        }
    }

    @Test
    fun topRequiresHistoricalStartButNotPaginationAndNeitherEndCanOverflow() {
        val away = short.copy(atTop = false)
        assertEquals(0f, pull.pull(150f, away))
        val top = short.copy(atBottom = false, appendReady = false, endReached = false)
        pull.pull(150f, top)
        assertNull(pull.release(away))
        pull.pull(150f, top)
        assertEquals(current, pull.release(top))
        val latest = LedgerPullSwitch(current, current, 136f)
        assertEquals(0f, latest.pull(150f, short))
        val earliest = LedgerPullSwitch(YearMonth.of(2000, 1), current, 136f)
        assertEquals(0f, earliest.pull(-150f, short))
    }

    @Test
    fun releaseUsesFinalDistanceNotPeakInBothDirections() {
        for (sign in listOf(1f, -1f)) {
            pull.pull(sign * 160, short)
            pull.retract(-sign * 25)
            assertNull(pull.release(short))
            assertEquals(0f, pull.distance)
        }
    }

    @Test
    fun reversingThroughZeroReturnsRemainderToList() {
        pull.pull(150f, short)
        assertEquals(-150f, pull.retract(-180f))
        assertEquals(0f, pull.distance)
        pull.pull(-140f, short)
        assertEquals(month.minusMonths(1), pull.release(short))
    }

    @Test
    fun onlyActiveTouchCanPullAndFlingIsConsumedOnce() = runTest {
        val drag = Offset(0f, 150f)
        assertEquals(Offset.Zero, gesture.onPostScroll(Offset.Zero, drag, touch))
        gesture.begin()
        val fling = NestedScrollSource.SideEffect
        assertEquals(Offset.Zero, gesture.onPostScroll(Offset.Zero, drag, fling))
        assertEquals(drag, gesture.onPostScroll(Offset.Zero, drag, touch))
        up()
        assertEquals(150f, gesture.distance)
        assertEquals(0, switches.size)
        assertEquals(speed, gesture.onPreFling(Velocity(20f, 800f)))
        assertEquals(Velocity.Zero, gesture.onPreFling(speed))
        assertEquals(listOf(current to 150f), switches)
        assertEquals(Offset.Zero, gesture.onPostScroll(Offset.Zero, drag, touch))
    }

    @Test
    fun queuedRetractionAfterUpRunsBeforeFlingSettlement() = runTest {
        for (sign in listOf(1f, -1f)) {
            drag(sign * 160)
            up()
            gesture.onPreScroll(Offset(0f, -sign * 25), touch)
            assertEquals(sign * 135, gesture.distance)
            assertEquals(speed, gesture.onPreFling(speed))
            assertEquals(0f, gesture.distance)
        }
        assertEquals(0, switches.size)
    }

    @Test
    fun upDeltaCanRetractButNeverIncreaseFinalDistance() = runTest {
        drag(-160f)
        up(15f)
        gesture.onPreScroll(Offset(0f, 10f), touch)
        assertEquals(speed, gesture.onPreFling(speed))
        drag(135f)
        up(20f)
        assertEquals(speed, gesture.onPreFling(speed))
        assertEquals(0, switches.size)
        drag(150f)
        up(-14f)
        gesture.onPreFling(speed)
        assertEquals(listOf(current to 136f), switches)
    }

    @Test
    fun consumedUpIsSystemCancelAndDoesNotArmFling() = runTest {
        drag(-160f)
        up(consumed = true)
        assertEquals(0f, gesture.distance)
        assertEquals(Velocity.Zero, gesture.onPreFling(speed))
        assertEquals(0, switches.size)
    }

    @Test
    fun newTouchOrBlockedPagerDiscardsPendingRelease() = runTest {
        drag(160f)
        up()
        gesture.begin()
        assertEquals(0f, gesture.distance)
        assertEquals(Velocity.Zero, gesture.onPreFling(speed))
        drag(-160f)
        up()
        blocked = true
        assertEquals(Velocity.Zero, gesture.onPreFling(speed))
        assertEquals(0f, gesture.distance)
        assertEquals(0, switches.size)
    }

    @Test
    fun fullyRetractedPullStillStopsOneFling() = runTest {
        drag(-160f)
        gesture.onPreScroll(Offset(0f, 160f), touch)
        up()
        assertEquals(speed, gesture.onPreFling(speed))
        assertEquals(Velocity.Zero, gesture.onPreFling(speed))
        assertEquals(0, switches.size)
    }
}
