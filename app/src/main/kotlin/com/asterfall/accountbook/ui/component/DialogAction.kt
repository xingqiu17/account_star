package com.asterfall.accountbook.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

internal data class DialogAction(
    val label: Int,
    val enabled: Boolean = true,
    val dangerous: Boolean = false,
    val click: () -> Unit
)

private val darkDangerInk = Color(0xFF3B1209)
private const val LIGHT_ERROR_LUMINANCE = 0.5f

internal fun dangerInk(background: Color) =
    if (background.luminance() > LIGHT_ERROR_LUMINANCE) darkDangerInk else Color.White
