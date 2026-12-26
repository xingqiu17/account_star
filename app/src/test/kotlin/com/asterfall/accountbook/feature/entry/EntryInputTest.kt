package com.asterfall.accountbook.feature.entry

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryInputTest {
    @Test
    fun panelExitOnlySlidesRemainingPixels() {
        assertEquals(320, panelExitDistance(320, 0f))
        assertEquals(263, panelExitDistance(320, 56.6f))
        assertEquals(0, panelExitDistance(320, 320f))
        assertEquals(0, panelExitDistance(320, 400f))
    }

    @Test
    fun dismissesAtDistanceBoundaryEvenWithoutDownwardVelocity() {
        assertFalse(shouldDismissEntryPanel(55.9f, 0f))
        assertTrue(shouldDismissEntryPanel(56f, 0f))
        assertTrue(shouldDismissEntryPanel(60f, -950f))
    }

    @Test
    fun shortPullRequiresDownwardFlingAtVelocityBoundary() {
        assertFalse(shouldDismissEntryPanel(1f, 899.9f))
        assertTrue(shouldDismissEntryPanel(1f, 900f))
        assertFalse(shouldDismissEntryPanel(1f, -900f))
    }

    @Test
    fun onlyTouchAtTopMovesPanelAndCancellationClearsDistance() {
        val pull = Offset(0f, 60f)
        val user = NestedScrollSource.UserInput
        val drag = PanelDrag(ScrollState(0), 1f) { error("cancelled") }
        assertEquals(Offset.Zero, drag.onPostScroll(Offset.Zero, pull, user))
        drag.begin()
        val sideEffect = NestedScrollSource.SideEffect
        assertEquals(Offset.Zero, drag.onPostScroll(Offset.Zero, pull, sideEffect))
        assertEquals(pull, drag.onPostScroll(Offset.Zero, pull, user))
        assertEquals(Offset(0f, -5f), drag.onPreScroll(Offset(0f, -5f), user))
        assertEquals(55f, drag.distance)
        drag.cancel()
        assertEquals(0f, drag.distance)
        val scrolled = PanelDrag(ScrollState(1), 1f) { error("scrolled") }
        scrolled.begin()
        assertEquals(Offset.Zero, scrolled.onPostScroll(Offset.Zero, pull, user))
    }

    @Test
    fun flingConvertsPixelsAndSettlesOnlyOnce() = runBlocking {
        var collapsed = 0
        val drag = PanelDrag(ScrollState(0), 2f) { collapsed++ }
        drag.begin()
        drag.move(111f)
        drag.release(1799f)
        drag.finish()
        assertEquals(0, collapsed)
        assertEquals(0f, drag.distance)
        assertFalse(drag.closing)
        drag.begin()
        drag.move(2f)
        drag.release(1800f)
        val velocity = Velocity(0f, 50f)
        assertEquals(velocity, drag.onPreFling(velocity))
        assertEquals(Velocity.Zero, drag.onPreFling(velocity))
        assertEquals(1, collapsed)
        assertTrue(drag.closing)
        assertEquals(2f, drag.distance)
    }

    @Test
    fun slowFixedTouchIgnoresInflatedMovingLayerVelocity() = runBlocking {
        val drag = PanelDrag(ScrollState(0), 1f) { error("slow pull") }
        drag.begin()
        drag.move(40f)
        drag.release(500f)
        drag.onPreFling(Velocity(0f, 1179f))
        assertFalse(drag.closing)
        assertEquals(0f, drag.distance)
    }

    @Test
    fun handleDismissKeepsOffsetUntilReopened() {
        var collapsed = 0
        val drag = PanelDrag(ScrollState(0), 1f) { collapsed++ }
        drag.begin()
        assertTrue(drag.dragging)
        drag.move(56f)
        drag.release(0f)
        assertFalse(drag.dragging)
        drag.finish()
        assertTrue(drag.closing)
        assertEquals(56f, drag.distance)
        drag.cancel()
        drag.begin()
        assertEquals(0f, drag.move(-10f))
        drag.finish()
        assertEquals(1, collapsed)
        assertEquals(56f, drag.distance)
        drag.reopen()
        assertFalse(drag.dragging)
        assertFalse(drag.closing)
        assertEquals(0f, drag.distance)
    }

    @Test
    fun onlyOpenPanelBelowViewportBoundaryUsesPageScroll() {
        assertTrue(isCompactEntryViewport(96f, true))
        assertTrue(isCompactEntryViewport(279.9f, true))
        assertFalse(isCompactEntryViewport(280f, true))
        assertFalse(isCompactEntryViewport(96f, false))
    }

    private var requests = 0
    private val input = EntryInput { requests++ }

    @Test
    fun hiddenAfterVisibleReturnsOnceAndResetsForNextName() {
        input.nameFocus(true)
        input.observe(active = true, visible = false)
        input.observe(active = true, visible = true)
        assertTrue(input.naming)
        input.observe(active = true, visible = false)
        assertFalse(input.naming)
        input.nameFocus(true)
        input.observe(active = true, visible = false)
        assertTrue(input.naming)
        assertEquals(1, requests)
    }

    @Test
    fun hardwareKeyboardKeepsNameUntilAmountTap() {
        input.nameFocus(true)
        repeat(3) { input.observe(active = true, visible = false) }
        assertEquals(0, requests)
        input.amount()
        assertFalse(input.naming)
        assertEquals(1, requests)
    }

    @Test
    fun dialogSavingOrPauseInterruptsImeObservation() {
        input.nameFocus(true)
        input.observe(active = true, visible = true)
        input.observe(active = false, visible = false)
        input.observe(active = true, visible = false)
        assertTrue(input.naming)
        assertEquals(0, requests)
    }

    @Test
    fun firstBackOnlyReturnsToAmount() {
        input.nameFocus(true)
        input.observe(active = true, visible = true)
        assertTrue(input.consumeBack())
        input.observe(active = true, visible = false)
        assertFalse(input.consumeBack())
        assertEquals(1, requests)
    }
}
