package com.asterfall.accountbook

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class StartupAppearanceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lightModeUsesTheApprovedBackground() {
        checkAppearance(false, 1f, Color(0xFFFFFCF6))
    }

    @Test
    fun darkModeKeepsTextReachableAtDoubleFontScale() {
        checkAppearance(true, 2f, Color(0xFF1A1916))
    }

    private fun checkAppearance(dark: Boolean, scale: Float, expected: Color) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.DarkMode(dark) then
                    DeviceConfigurationOverride.FontScale(scale)
            ) {
                StartupScreen()
            }
        }
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(expected, pixels[4, pixels.height / 2])
        listOf(R.string.app_name, R.string.startup_message, R.string.startup_detail).forEach {
            compose.onNodeWithText(context.getString(it)).performScrollTo().assertIsDisplayed()
        }
    }
}
