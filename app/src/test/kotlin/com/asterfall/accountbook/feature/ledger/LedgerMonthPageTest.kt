package com.asterfall.accountbook.feature.ledger

import androidx.compose.foundation.pager.PagerState
import androidx.compose.ui.unit.IntSize
import java.time.YearMonth
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
