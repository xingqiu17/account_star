package com.asterfall.accountbook.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.asterfall.accountbook.feature.search.toggleCategory
import com.asterfall.accountbook.ui.theme.DarkColors
import com.asterfall.accountbook.ui.theme.LightColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageOneComponentsTest {
    @Test
    fun typicalPhonesKeepFourColumnsAfterSidePadding() {
        for (screen in 360..430) {
            assertEquals(4, categoryGridColumns(screen - 32f, 1f))
            assertEquals(4, categoryGridColumns(screen - 32f, 0.85f))
        }
    }

    @Test
    fun narrowWidthsAndLargeFontsKeepAtLeastThreeColumns() {
        assertEquals(3, categoryGridColumns(327.99f, 1f))
        assertEquals(3, categoryGridColumns(398f, 1.25f))
        assertEquals(3, categoryGridColumns(240f, 2f))
        assertEquals(4, categoryGridColumns(410f, 1.25f))
    }

    @Test
    fun wideScreensCapAtFiveColumns() {
        assertEquals(4, categoryGridColumns(409.99f, 1f))
        assertEquals(5, categoryGridColumns(410f, 1f))
        assertEquals(5, categoryGridColumns(960f, 1f))
    }

    @Test
    fun togglingFilterOptionsPreservesOtherSelectionsAndOriginalDraft() {
        val original = listOf(1L, 2L)
        val added = toggleCategory(original, 3L)
        assertEquals(listOf(1L, 2L, 3L), added)
        assertEquals(listOf(1L, 3L), toggleCategory(added, 2L))
        assertEquals(original, toggleCategory(added, 3L))
        assertTrue(toggleCategory(listOf(1L), 1L).isEmpty())
    }

    @Test
    fun dangerousActionsUseHighContrastInkInBothThemes() {
        assertEquals(Color.White, dangerInk(LightColors.error))
        assertEquals(Color(0xFF3B1209), dangerInk(DarkColors.error))
        for (theme in listOf(LightColors, DarkColors)) {
            val ink = dangerInk(theme.error).luminance()
            val fill = theme.error.luminance()
            assertTrue((maxOf(ink, fill) + 0.05f) / (minOf(ink, fill) + 0.05f) >= 4.5f)
        }
    }
}
