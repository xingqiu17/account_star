package com.asterfall.accountbook.feature.ledger

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

@Composable
internal fun Modifier.ledgerLandscape(landscape: Painter, quiet: Boolean): Modifier {
    val warm = LocalAccountBookColors.current
    val dark = warm.headerStart.luminance() < 0.5f
    val opacity = when {
        quiet -> 0.18f
        dark -> 0.38f
        else -> 1f
    }
    return drawWithCache {
        // 以右下角为锚点等比缩放，宽屏也保持太阳为正圆。只随尺寸和主题重建。
        val ratio = landscape.intrinsicSize.width / landscape.intrinsicSize.height
        val width = minOf(size.width, size.height * ratio)
        val scene = Size(width, width / ratio)
        val sky = Brush.verticalGradient(listOf(warm.headerStart, warm.headerEnd))
        val veil = Brush.horizontalGradient(
            0f to warm.headerStart,
            0.26f to warm.headerStart.copy(alpha = 0.92f),
            0.53f to warm.headerStart.copy(alpha = if (dark) 0.85f else 0.64f),
            (if (dark) 1f else 0.78f) to warm.headerStart.copy(alpha = 0f),
            startX = size.width - width
        )
        onDrawBehind {
            drawRect(sky)
            if (width > 0f) {
                translate(size.width - scene.width, size.height - scene.height) {
                    with(landscape) { draw(scene, alpha = opacity) }
                }
                drawRect(veil)
            }
        }
    }
}
