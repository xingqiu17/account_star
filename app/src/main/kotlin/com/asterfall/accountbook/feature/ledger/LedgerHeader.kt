package com.asterfall.accountbook.feature.ledger

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

@Composable
internal fun Modifier.headerLight(topBar: Boolean): Modifier {
    val warm = LocalAccountBookColors.current
    val dark = warm.headerStart.luminance() < 0.5f
    val light = if (dark) Color(0xFFFFD88A) else Color.White
    return drawWithCache {
        val w = size.width
        val h = 260.dp.toPx()
        val outer = Path().apply {
            moveTo(w * 0.94f, -h)
            cubicTo(w * 0.98f, 0f, w * 0.05f, h * 0.35f, w, h * 1.4f)
            cubicTo(w * 0.36f, h * 0.4f, w * 1.2f, 0f, w * 0.94f, -h)
        }
        val inner = Path().apply {
            moveTo(w * 1.1f, -h * 0.6f)
            cubicTo(w, 0f, w * 0.38f, h * 0.42f, w * 1.1f, h)
            cubicTo(w * 0.65f, h * 0.44f, w * 1.15f, 0f, w * 1.1f, -h * 0.6f)
        }
        val gradient = Brush.verticalGradient(listOf(warm.headerStart, warm.headerEnd))
        onDrawBehind {
            if (!topBar) drawRect(gradient)
            // 光带以顶栏底边和汇总顶边为接缝，不依赖列表滚动偏移。
            clipRect {
                translate(top = if (topBar) size.height else 0f) {
                    drawPath(outer, light.copy(alpha = if (dark) 0.08f else 0.16f))
                    drawPath(inner, light.copy(alpha = if (dark) 0.05f else 0.10f))
                }
            }
        }
    }
}
