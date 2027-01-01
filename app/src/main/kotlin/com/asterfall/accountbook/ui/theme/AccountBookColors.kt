package com.asterfall.accountbook.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

internal fun TextStyle.tabularNumbers() = copy(fontFeatureSettings = "tnum")

internal data class AccountBookColors(
    val headerStart: Color,
    val headerEnd: Color,
    val headerInk: Color,
    val income: Color,
    val expenseBackground: Color,
    val incomeBackground: Color,
    val categoryInk: Color,
    val divider: Color,
    val card: Color,
    val sheet: Color,
    val highlight: Color,
    val mutedSurface: Color
)

private val light = AccountBookColors(
    Color(0xFFFFE195),
    Color(0xFFFFD477),
    Color(0xFF32250D),
    Color(0xFF126B52),
    Color(0xFFFFF0CC),
    Color(0xFFE1F1E9),
    Color(0xFF80591D),
    LightColors.outlineVariant,
    card = LightColors.surfaceContainerLowest,
    sheet = LightColors.surface,
    highlight = LightColors.secondaryContainer,
    mutedSurface = Color(0xFFF5F1E9)
)
private val dark = AccountBookColors(
    Color(0xFF554020),
    Color(0xFF4C381D),
    Color(0xFFFFF3D9),
    Color(0xFF8CD8B9),
    Color(0xFF40331F),
    Color(0xFF1E392E),
    Color(0xFFF5CF7E),
    DarkColors.outlineVariant,
    card = Color(0xFF25231F),
    sheet = Color(0xFF23211C),
    highlight = DarkColors.secondaryContainer,
    mutedSurface = DarkColors.surfaceVariant
)
internal val LocalAccountBookColors = staticCompositionLocalOf { light }

@Composable
fun AccountBookTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAccountBookColors provides if (darkTheme) dark else light) {
        MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
    }
}
