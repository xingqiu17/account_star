package com.asterfall.accountbook.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test
    fun warmContainersMatchApprovedPalette() {
        assertEquals(Color(0xFFFFFFFF), LightColors.surfaceContainerLowest)
        assertEquals(Color(0xFFFBF6EC), LightColors.surfaceContainerLow)
        assertEquals(Color(0xFFF6EFE2), LightColors.surfaceContainer)
        assertEquals(Color(0xFFEFE7D7), LightColors.surfaceContainerHigh)
        assertEquals(Color(0xFFE8DEC9), LightColors.surfaceContainerHighest)
        assertEquals(Color(0xFFFFF0CC), LightColors.secondaryContainer)
        assertEquals(Color(0xFF141310), DarkColors.surfaceContainerLowest)
        assertEquals(Color(0xFF211F1B), DarkColors.surfaceContainerLow)
        assertEquals(Color(0xFF262420), DarkColors.surfaceContainer)
        assertEquals(Color(0xFF2E2B26), DarkColors.surfaceContainerHigh)
        assertEquals(Color(0xFF38342E), DarkColors.surfaceContainerHighest)
        assertEquals(Color(0xFF40331F), DarkColors.secondaryContainer)
    }

    @Test
    fun landscapeThemeUsesWarmDividersAndSecondaryText() {
        assertEquals(Color(0xFFEAE4D9), LightColors.outlineVariant)
        assertEquals(Color(0xFF393632), DarkColors.outlineVariant)
        assertEquals(Color(0xFF756C5E), LightColors.onSurfaceVariant)
        assertEquals(Color(0xFFC8BFB2), DarkColors.onSurfaceVariant)
        for (scheme in listOf(LightColors, DarkColors)) {
            val ink = scheme.onSurfaceVariant.luminance()
            val fill = scheme.secondaryContainer.luminance()
            val contrast = (maxOf(ink, fill) + 0.05f) / (minOf(ink, fill) + 0.05f)
            assertTrue(contrast >= 4.5f)
        }
    }

    @Test
    fun startupPaletteMatchesTheApprovedColors() {
        assertEquals(Color(0xFFFFFCF6), LightColors.background)
        assertEquals(Color(0xFF292620), LightColors.onBackground)
        assertEquals(Color(0xFFFFBF32), LightColors.primary)
        assertEquals(Color(0xFF1A1916), DarkColors.background)
        assertEquals(Color(0xFFF8F3EB), DarkColors.onBackground)
        assertEquals(Color(0xFFFFCA56), DarkColors.primary)
    }
}
