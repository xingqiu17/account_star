package com.asterfall.accountbook.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeTest {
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
