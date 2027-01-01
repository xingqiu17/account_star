package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.ColorUtils
import com.asterfall.accountbook.data.database.PresetCategories
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.theme.AccountBookTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ForcedThemeIconTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lightSystemWithDarkApp() = verify(true)

    @Test
    fun darkSystemWithLightApp() = verify(false)

    private fun verify(dark: Boolean) {
        val selected = mutableStateOf(PresetCategories.all.first())
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.DarkMode(!dark)) {
                AccountBookTheme(dark) {
                    Box(Modifier.testTag("icon")) {
                        CategoryIcon(selected.value.iconKey, selected.value.type)
                    }
                }
            }
        }
        val brown = if (dark) Color(0xFFF5CF7E) else Color(0xFF80591D)
        val green = if (dark) Color(0xFF8CD8B9) else Color(0xFF126B52)
        val expense = if (dark) Color(0xFF40331F) else Color(0xFFFFF0CC)
        val income = if (dark) Color(0xFF1E392E) else Color(0xFFE1F1E9)
        for (item in PresetCategories.initial) {
            compose.runOnIdle { selected.value = item }
            val pixels = compose.onNodeWithTag("icon").captureToImage().toPixelMap()
            val ink = if (item.type == TransactionType.INCOME) green else brown
            val background = if (item.type == TransactionType.INCOME) income else expense
            val colors = buildSet {
                for (x in 0 until pixels.width) {
                    for (y in 0 until pixels.height) add(pixels[x, y])
                }
            }
            assertTrue(item.iconKey, background in colors && ink in colors)
            assertTrue(ColorUtils.calculateContrast(ink.toArgb(), background.toArgb()) >= 3.0)
        }
    }
}
