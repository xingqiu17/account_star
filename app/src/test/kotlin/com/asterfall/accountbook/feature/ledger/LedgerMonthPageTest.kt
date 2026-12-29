package com.asterfall.accountbook.feature.ledger

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.unit.IntSize
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerMonthPageTest {
    @Test
    fun firstMonthIsPageZeroAndCurrentIsInclusive() {
        val first = YearMonth.of(2000, 1)
        assertEquals(first, monthAtPage(0))
        assertEquals(0, pageOfMonth(first))
        assertEquals(1, ledgerMonthCount(first))
        val current = YearMonth.of(2027, 1)
        assertEquals(325, ledgerMonthCount(current))
        assertEquals(324, pageOfMonth(current))
        assertEquals(current, monthAtPage(ledgerMonthCount(current) - 1))
    }

    @Test
    fun deferredAlignmentOnlyAppliesWhenGestureReturnsToItsStartingMonth() {
        val start = YearMonth.of(2026, 12)
        val target = start.plusMonths(1)
        val pending = PendingAlignment(start, target)
        assertEquals(target, pending.resolve(start))
        assertNull(pending.resolve(start.minusMonths(1)))
        assertNull(pending.resolve(target))
    }

    @Test
    fun onlyTargetsOutsideTheWarmWindowNeedPreloading() {
        val loaded = setOf(monthAtPage(10), monthAtPage(11), monthAtPage(12))
        assertFalse(shouldPreloadMonth(monthAtPage(10), loaded))
        assertFalse(shouldPreloadMonth(monthAtPage(12), loaded))
        assertTrue(shouldPreloadMonth(monthAtPage(9), loaded))
        assertTrue(shouldPreloadMonth(monthAtPage(13), loaded))
    }

    @Test
    fun warmSwipeSkipsPreloadAndMissingTargetLoadsBeforeItIsVisible() {
        val loaded = setOf(monthAtPage(10), monthAtPage(11), monthAtPage(12))
        assertNull(firstMissingMonth(listOf(10, 11), 10, loaded))
        assertNull(firstMissingMonth(listOf(11, 12), 12, loaded))
        assertEquals(monthAtPage(13), firstMissingMonth(listOf(11, 12), 13, loaded))
        assertEquals(monthAtPage(9), firstMissingMonth(emptyList(), 9, loaded))
    }

    @Test
    fun interruptedFlingPrioritizesFirstMissingVisibleMonthOverStaleTarget() {
        val loaded = setOf(monthAtPage(10), monthAtPage(11), monthAtPage(12))
        assertEquals(monthAtPage(9), firstMissingMonth(listOf(9, 10), 11, loaded))
        assertEquals(monthAtPage(13), firstMissingMonth(listOf(12, 13), 11, loaded))
        assertEquals(monthAtPage(13), firstMissingMonth(listOf(13, 14), 15, loaded))
    }

    @Test
    fun resetSkipsOnlyTheExactTopAndRetriesAfterInterruption() = runTest {
        assertTrue(resetPagePosition(0, 0) { error("unexpected scroll") })
        assertFalse(resetPagePosition(0, 1) { throw CancellationException() })
        var calls = 0
        assertTrue(resetPagePosition(0, 1) { calls++ })
        assertTrue(resetPagePosition(1, 0) { calls++ })
        assertEquals(2, calls)
    }

    @Test
    fun resetInterruptsFlingButYieldsToUserDragUntilRetry() = runTest {
        val mutex = MutatorMutex()
        fun scroll(priority: MutatePriority) = launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.mutate(priority) { awaitCancellation() }
        }
        suspend fun reset() = resetPagePosition(1, 0) { mutex.mutate { } }

        val fling = scroll(MutatePriority.Default)
        assertTrue(reset())
        assertTrue(fling.isCancelled)

        val drag = scroll(MutatePriority.UserInput)
        assertFalse(reset())
        assertTrue(drag.isActive)
        drag.cancelAndJoin()
        assertTrue(reset())
    }

    @Test
    fun resetPropagatesPageScopeCancellation() = runTest {
        var returned = false
        launch {
            resetPagePosition(1, 0) {
                cancel()
                throw CancellationException()
            }
            returned = true
        }.join()
        assertFalse(returned)
    }

    @Test
    fun verticalTransitionTakesPriorityOverCurrentPage() {
        val state = PagerState(2) { 3 }
        assertEquals(monthAtPage(1), state.headerMonth(monthAtPage(1)))
        assertEquals(monthAtPage(2), state.headerMonth(null))
    }

    @Test
    fun headerFollowsCurrentPageNotPredictedDestination() = runTest {
        val state = object : PagerState(1, 0f) {
            override val pageCount = 3
            override val isScrollInProgress = true
        }
        val pager = LedgerMonthPager(state, backgroundScope) {}
        with(state) {
            val scroll = object : ScrollScope {
                override fun scrollBy(pixels: Float) = pixels
            }
            scroll.updateTargetPage(2)
            assertEquals(2, state.targetPage)
            assertEquals(monthAtPage(1), pager.target)
            scroll.updateCurrentPage(2)
            assertEquals(monthAtPage(2), pager.target)
        }
    }

    @Test
    fun verticalPushRequiresMotionAndRecordedPixels() {
        assertFalse(canPushMonth(null, false))
        assertFalse(canPushMonth(IntSize(0, 500), false))
        assertFalse(canPushMonth(IntSize(400, 0), false))
        assertFalse(canPushMonth(IntSize(400, 500), true))
        assertTrue(canPushMonth(IntSize(400, 500), false))
    }

    @Test
    fun immediateReturnKeepsResetPendingAndCancelledSwipeDoesNotIncrement() = runTest {
        val current = monthAtPage(2)
        val previous = monthAtPage(1)
        val selected = mutableListOf<YearMonth>()
        val pager = LedgerMonthPager(PagerState(2) { 3 }, backgroundScope) { selected.add(it) }
        pager.confirm(current)
        assertEquals(0, pager.resetToken(current))
        pager.jump(previous)
        pager.jump(current)
        pager.confirm(current)
        assertEquals(1, pager.resetToken(current))
        assertEquals(1, pager.resetToken(previous))
        assertEquals(listOf(previous, current), selected)
        pager.confirm(previous)
        assertEquals(2, pager.resetToken(current))
    }

    @Test
    fun interruptingGestureBlocksRowActionsUntilAllPointersLift() = runTest {
        val pager = LedgerMonthPager(PagerState(2) { 3 }, this) {}
        val anchor = DeleteAnchor(8, 12, pager) {}
        assertFalse(anchor.rowBlocked)
        pager.tapBlocked = true
        assertTrue(anchor.rowBlocked)
        pager.interrupt()
        assertTrue(anchor.rowBlocked)
        pager.tapBlocked = false
        assertFalse(anchor.rowBlocked)
    }

    @Test
    fun adjacentPagesIncreaseChronologicallyAcrossYearBoundary() {
        assertEquals(YearMonth.of(2000, 12), monthAtPage(11))
        assertEquals(YearMonth.of(2001, 1), monthAtPage(12))
        assertEquals(YearMonth.of(2001, 2), monthAtPage(13))
    }
}
