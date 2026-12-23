package com.asterfall.accountbook.feature.ledger

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

@Composable
internal fun Modifier.headerLight(topBar: Boolean): Modifier {
    val warm = LocalAccountBookColors.current
    val dark = warm.headerStart.luminance() < 0.5f
    val light = if (dark) Color(0xFFFFD88A) else Color(0xFFFFFAEE)
    return drawWithCache {
        val w = size.width
        val h = 260.dp.toPx()
        val gradient = Brush.linearGradient(
            listOf(warm.headerStart, warm.headerEnd),
            start = Offset.Zero,
            end = Offset(0f, size.height)
        )
        // 圆心置于画布右侧，两侧都渐隐，避免曲面出现硬边。
        val outer = Brush.radialGradient(
            0.48f to Color.Transparent,
            0.62f to light.copy(alpha = if (dark) 0.04f else 0.08f),
            0.74f to light.copy(alpha = if (dark) 0.11f else 0.22f),
            0.86f to light.copy(alpha = if (dark) 0.04f else 0.08f),
            1f to Color.Transparent,
            center = Offset(w * 1.28f, h * 0.48f),
            radius = w * 0.96f
        )
        val inner = Brush.radialGradient(
            0.36f to Color.Transparent,
            0.68f to Color(0xFFFFD88A).copy(alpha = if (dark) 0.06f else 0.14f),
            1f to Color.Transparent,
            center = Offset(w * 1.2f, h * 0.58f),
            radius = w * 0.64f
        )
        onDrawBehind {
            if (!topBar) drawRect(gradient)
            // 顶栏底边与汇总顶边共用原点，背景渐变不随光带平移。
            clipRect {
                translate(top = if (topBar) size.height else 0f) {
                    val origin = Offset(0f, if (topBar) -size.height else 0f)
                    drawRect(outer, topLeft = origin, size = size)
                    drawRect(inner, topLeft = origin, size = size)
                }
            }
        }
    }
}
