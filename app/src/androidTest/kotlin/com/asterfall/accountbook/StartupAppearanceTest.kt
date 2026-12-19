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
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.backup.FaultActions
import com.asterfall.accountbook.feature.backup.RecoveryViewModel
import com.asterfall.accountbook.navigation.FaultScreen
import com.asterfall.accountbook.ui.theme.AccountBookTheme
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
        val app = context.applicationContext as IsolatedApplication
        assertEquals(false, app.backgroundCopies)
        val services = app.ledgerProtection
        val model = RecoveryViewModel(services.recovery, services.diagnostics)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.DarkMode(dark) then
                    DeviceConfigurationOverride.FontScale(scale)
            ) {
                AccountBookTheme {
                    androidx.compose.material3.Surface {
                        FaultScreen(AppError.LEDGER_INCOMPLETE) {
                            FaultActions({}, model)
                        }
                    }
                }
            }
        }
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertEquals(expected, pixels[4, pixels.height / 2])
        listOf(
            R.string.fault_title,
            R.string.fault_detail,
            R.string.reopen,
            R.string.fault_recover,
            R.string.diagnostic_export
        ).forEach {
            compose.onNodeWithText(context.getString(it)).performScrollTo().assertIsDisplayed()
        }
    }
}
