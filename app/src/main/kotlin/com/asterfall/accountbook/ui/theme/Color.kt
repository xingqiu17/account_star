package com.asterfall.accountbook.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

internal val LightColors = lightColorScheme(
    primary = Color(0xFFFFBF32),
    onPrimary = Color(0xFF32250D),
    background = Color(0xFFFFFCF6),
    onBackground = Color(0xFF292620),
    surface = Color(0xFFFFFCF6),
    onSurface = Color(0xFF292620),
    onSurfaceVariant = Color(0xFF70695C),
    outlineVariant = Color(0xFFEDE8DF),
    error = Color(0xFFA63421)
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFFFCA56),
    onPrimary = Color(0xFF32250D),
    background = Color(0xFF1A1916),
    onBackground = Color(0xFFF8F3EB),
    surface = Color(0xFF1A1916),
    onSurface = Color(0xFFF8F3EB),
    onSurfaceVariant = Color(0xFFC8BFB2),
    outlineVariant = Color(0xFF373530),
    error = Color(0xFFFFAC98)
)
