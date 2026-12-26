package com.asterfall.accountbook.feature.ledger

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerBottomBarTest {
    @Test
    fun capsuleDistinguishesSelectionAndInteraction() {
        val highlight = Color(0xFFFFDF82)
        assertEquals(Color.Transparent, capsuleColor(false, false, highlight))
        assertEquals(highlight.copy(alpha = 0.65f), capsuleColor(false, true, highlight))
        assertEquals(highlight, capsuleColor(true, false, highlight))
        assertTrue(capsuleColor(true, true, highlight).red < highlight.red)
    }
}
