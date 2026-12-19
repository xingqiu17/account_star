package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseRing
import com.asterfall.accountbook.domain.model.Sector
import com.asterfall.accountbook.domain.rule.AmountRules
import java.time.LocalDate
import kotlin.math.atan2
import kotlin.math.roundToInt

private const val FULL_TURN = 360f
private const val START = -90f
private const val RADIUS = 0.4f
private const val LINE_INSET = 0.05f
private val palette = listOf(
    Color(0xFFE39C18),
    Color(0xFF3C9484),
    Color(0xFF567AC4),
    Color(0xFFBF6686),
    Color(0xFF8B6ABB),
    Color(0xFFD0673B)
)

internal fun sectorColor(ring: ExpenseRing, item: Sector) =
    if (item.category == null) Color.Gray else palette[ring.sectors.indexOf(item)]

@Composable
internal fun percentage(amount: Long, total: Long) =
    stringResource(R.string.percentage, amount * 100.0 / total)

@Composable
internal fun Donut(ring: ExpenseRing, selected: Sector?, select: (Sector?) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                Modifier.matchParentSize().pointerInput(ring) {
                    detectTapGestures { point ->
                        val delta = point - Offset(size.width / 2f, size.height / 2f)
                        val ratio = delta.getDistance() / size.width
                        if (ratio <= 0.5f) select(if (ratio < 0.3f) null else ring.hit(delta))
                    }
                }
            ) {
                val radius = size.minDimension * RADIUS
                var angle = START
                ring.sectors.forEach { item ->
                    val sweep = FULL_TURN * item.amountFen / ring.totalFen
                    val width = if (item == selected) 0.19f else 0.13f
                    drawArc(
                        sectorColor(ring, item),
                        angle,
                        sweep,
                        false,
                        center - Offset(radius, radius),
                        Size(radius * 2, radius * 2),
                        style = Stroke(width * size.minDimension)
                    )
                    angle += sweep
                }
            }
            Column(
                Modifier.fillMaxWidth(0.54f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val label = when {
                    selected == null -> stringResource(R.string.month_expense)
                    selected.category == null -> stringResource(R.string.other_categories)
                    else -> requireNotNull(selected.category).name
                }
                Text(label, textAlign = TextAlign.Center)
                Text(AmountRules.display(selected?.amountFen ?: ring.totalFen))
                if (selected == null) {
                    Text(stringResource(R.string.expense_count, ring.count))
                } else {
                    Text(percentage(selected.amountFen, ring.totalFen))
                }
            }
        }
    }
}

private fun ExpenseRing.hit(delta: Offset): Sector {
    val angle = Math.toDegrees(atan2(delta.y, delta.x).toDouble())
    val fraction = (angle - START + FULL_TURN) % FULL_TURN / FULL_TURN
    var sum = 0L
    return sectors.firstOrNull {
        sum += it.amountFen
        fraction * totalFen < sum
    } ?: sectors.last()
}

@Composable
internal fun TrendLine(rows: List<DailyExpense>, date: LocalDate?, select: (Int) -> Unit) {
    val line = MaterialTheme.colorScheme.primary
    val highlight = MaterialTheme.colorScheme.onSurface
    val peak = rows.maxOf { it.amountFen }.coerceAtLeast(1)
    Canvas(
        Modifier.fillMaxWidth().height(190.dp).pointerInput(rows.size) {
            // 子画布先消费移动，不把拖动交给外层横滑切月。
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                select(dayIndex(down.position.x, size.width, rows.size))
                do {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    select(dayIndex(change.position.x, size.width, rows.size))
                    change.consume()
                } while (change.pressed)
            }
        }
    ) {
        val span = 1f - 2 * LINE_INSET
        val step = size.width * span / rows.lastIndex.coerceAtLeast(1)
        var previous: Offset? = null
        rows.forEachIndexed { index, row ->
            val x = if (rows.size == 1) center.x else size.width * LINE_INSET + index * step
            val y = size.height * (1f - LINE_INSET - span * row.amountFen / peak)
            val point = Offset(x, y)
            previous?.let { drawLine(line, it, point, 2.dp.toPx()) }
            drawCircle(line, 3.dp.toPx(), point)
            if (row.date == date) drawCircle(highlight, 5.dp.toPx(), point)
            previous = point
        }
    }
}

internal fun dayIndex(x: Float, width: Int, count: Int): Int {
    val position = (x / width - LINE_INSET) / (1f - 2 * LINE_INSET)
    return (position.coerceIn(0f, 1f) * (count - 1)).roundToInt()
}
