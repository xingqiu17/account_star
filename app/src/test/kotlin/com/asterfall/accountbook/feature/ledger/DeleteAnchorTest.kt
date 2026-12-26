package com.asterfall.accountbook.feature.ledger

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteAnchorTest {
    private val anchor = DeleteAnchor(8, 12) {}.apply { viewport = Rect(20f, 50f, 320f, 450f) }
    private val row = IntRect(40, 150, 280, 210)

    private fun PopupPositionProvider.position(height: Int = 50, bounds: IntRect = row) =
        calculatePosition(bounds, IntSize(400, 500), LayoutDirection.Ltr, IntSize(80, height))

    @Test
    fun dismissKeepsViewportForNextLongPressWithoutRelayout() {
        val viewport = anchor.viewport
        anchor.dismiss()
        anchor.dismiss()
        assertEquals(2, anchor.dismissToken)
        assertEquals(viewport, anchor.viewport)
        assertEquals(IntOffset(232, 178), anchor.provider(IntOffset(320, 240)).position())
    }

    @Test
    fun missingLayoutSnapshotsFallbackViewportForEachPopup() {
        val touch = IntOffset(320, 240)
        val first = anchor.provider(touch)
        anchor.dismiss()
        anchor.viewport = Rect(20f, 50f, 200f, 450f)
        assertEquals(1, anchor.dismissToken)
        assertEquals(232, first.position().x)
        assertEquals(112, anchor.provider(touch).position().x)
    }

    @Test
    fun eachPopupKeepsItsWindowTouch() {
        val first = anchor.provider(IntOffset(120, 240))
        val second = anchor.provider(IntOffset(190, 280))
        assertEquals(IntOffset(80, 178), first.position())
        assertEquals(IntOffset(150, 218), second.position())
    }

    @Test
    fun clampsBothEdgesAndAlignsWidePopupLeft() {
        assertEquals(28, anchor.provider(IntOffset(20, 240)).position().x)
        assertEquals(232, anchor.provider(IntOffset(320, 240)).position().x)
        anchor.viewport = Rect(20f, 50f, 100f, 450f)
        assertEquals(28, anchor.provider(IntOffset(90, 240)).position().x)
    }

    @Test
    fun flipsBelowNearTop() {
        assertEquals(82, anchor.provider(IntOffset(200, 70)).position().y)
    }

    @Test
    fun insufficientSpaceUsesLargerSideThenClamps() {
        assertEquals(50, anchor.provider(IntOffset(200, 260)).position(250).y)
        assertEquals(200, anchor.provider(IntOffset(200, 240)).position(250).y)
    }

    @Test
    fun noTouchUsesRowCenterAndEdges() {
        val fallback = anchor.provider(null)
        assertEquals(IntOffset(120, 88), fallback.position())
        assertEquals(IntOffset(120, 122), fallback.position(bounds = IntRect(40, 50, 280, 110)))
    }
}
