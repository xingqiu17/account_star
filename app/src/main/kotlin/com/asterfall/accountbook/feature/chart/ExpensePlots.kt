package com.asterfall.accountbook.feature.chart

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseRing
import com.asterfall.accountbook.domain.model.Sector
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

private const val FULL_TURN = 360f
private const val START = -90f
private const val RADIUS = 0.4f
private const val LINE_INSET = 0.05f
private const val SPAN = 1f - 2 * LINE_INSET
private const val MAX_TICKS = 4
private const val CENTER_FRACTION = 0.5f
private val palette = listOf(
    Color(0xFFE8A225),
    Color(0xFF359683),
    Color(0xFF4F7CC7),
    Color(0xFFD66B7A),
    Color(0xFF8D6EC2),
    Color(0xFFDF7641)
)

@Composable
internal fun sectorColor(ring: ExpenseRing, item: Sector): Color = when {
    item.category != null -> palette[ring.sectors.indexOf(item)]
    MaterialTheme.colorScheme.surface.luminance() < 0.5f -> Color(0xFF787268)
    else -> Color(0xFFABA497)
}

@Composable
internal fun percentage(amount: Long, total: Long) =
    stringResource(R.string.percentage, amount * 100.0 / total)

@Composable
internal fun Donut(ring: ExpenseRing, selected: Sector?, select: (Sector?) -> Unit) {
    val colors = ring.sectors.map { sectorColor(ring, it) }
    val emphasis = ring.sectors.map {
        animateFloatAsState(if (it == selected) 1f else 0f, tween(180), label = "sector")
    }
    val other = stringResource(R.string.other_categories)
    val actions = ring.sectors.map { item ->
        CustomAccessibilityAction(item.category?.name ?: other) {
            select(item)
            true
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f)
                .semantics(mergeDescendants = true) { customActions = actions },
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
                var angle = START
                ring.sectors.forEachIndexed { index, item ->
                    val sweep = FULL_TURN * item.amountFen / ring.totalFen
                    val gap = if (ring.sectors.size == 1) 0f else minOf(1.5f, sweep / 2)
                    val expansion = emphasis[index].value
                    val radius = size.minDimension * (RADIUS + 0.01f * expansion)
                    drawArc(
                        colors[index],
                        angle + gap / 2,
                        sweep - gap,
                        false,
                        center - Offset(radius, radius),
                        Size(radius * 2, radius * 2),
                        style = Stroke((0.13f + 0.04f * expansion) * size.minDimension)
                    )
                    angle += sweep
                }
            }
            DonutLabel(ring, selected)
        }
    }
}

internal object RingLegend {
    private const val MIN_WIDTH_DP = 280f
    private const val MAX_FONT_SCALE = 1.25f

    fun columns(widthDp: Float, fontScale: Float): Int =
        if (widthDp < MIN_WIDTH_DP || fontScale > MAX_FONT_SCALE) 1 else 2

    @Composable
    fun Content(ring: ExpenseRing, active: Sector?, select: (Sector?) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val count = columns(maxWidth.value, LocalDensity.current.fontScale)
            Column {
                ring.sectors.chunked(count).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        row.forEach { sector ->
                            LegendItem(ring, sector, sector == active, Modifier.weight(1f)) {
                                select(sector)
                            }
                        }
                        if (row.size < count) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun LegendItem(
        ring: ExpenseRing,
        sector: Sector,
        active: Boolean,
        modifier: Modifier,
        click: () -> Unit
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(
            onClick = click,
            modifier = modifier.heightIn(min = 48.dp).semantics { selected = active },
            shape = RoundedCornerShape(10.dp),
            color = if (active) LocalAccountBookColors.current.highlight else Color.Transparent,
            contentColor = colors.onSurface,
            border = if (active) BorderStroke(1.dp, colors.primary) else null
        ) {
            Row(
                Modifier.padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(Modifier.size(10.dp).background(sectorColor(ring, sector), CircleShape))
                Text(
                    sector.category?.name ?: stringResource(R.string.other_categories),
                    Modifier.weight(1f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    percentage(sector.amountFen, ring.totalFen),
                    fontSize = 13.sp,
                    style = MaterialTheme.typography.labelMedium.tabularNumbers()
                )
            }
        }
    }
}

@Composable
private fun DonutLabel(ring: ExpenseRing, selected: Sector?) {
    val label = when {
        selected == null -> stringResource(R.string.month_expense)
        else -> selected.category?.name ?: stringResource(R.string.other_categories)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth(0.55f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = muted,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        ChartAmount(selected?.amountFen ?: ring.totalFen, 24.sp, alignment = TextAlign.Center)
        val detail = if (selected == null) {
            stringResource(R.string.expense_count, ring.count)
        } else {
            percentage(selected.amountFen, ring.totalFen)
        }
        Text(detail, color = muted, style = MaterialTheme.typography.labelMedium.tabularNumbers())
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

internal enum class TrendGesture {
    PENDING,
    SELECT,
    SCROLL;

    companion object {
        fun resolve(dx: Float, dy: Float, slop: Float): TrendGesture = when {
            dx * dx + dy * dy <= slop * slop -> PENDING
            abs(dx) > abs(dy) -> SELECT
            else -> SCROLL
        }
    }
}

@Composable
internal fun TrendLine(rows: List<DailyExpense>, date: LocalDate?, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val warm = LocalAccountBookColors.current
    val peak = remember(rows) { rows.maxOf { it.amountFen } }
    val index = rows.indexOfFirst { it.date == date }
    val ticks = minOf(rows.size, MAX_TICKS)
    val padding = 12.dp
    val input = Modifier.fillMaxWidth().pointerInput(rows.size) {
        val inset = padding.roundToPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            var gesture = TrendGesture.PENDING
            do {
                val change = awaitPointerEvent().changes.singleOrNull() ?: return@awaitEachGesture
                if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                if (gesture == TrendGesture.PENDING) {
                    val delta = change.position - down.position
                    gesture = TrendGesture.resolve(delta.x, delta.y, viewConfiguration.touchSlop)
                    if (gesture == TrendGesture.SCROLL) return@awaitEachGesture
                }
                if (gesture == TrendGesture.SELECT || !change.pressed) {
                    change.consume()
                    // 热区含内边距，选日坐标仍以画布为准。
                    val width = (size.width - 2 * inset).coerceAtLeast(1)
                    select(dayIndex(change.position.x - inset, width, rows.size))
                }
            } while (change.pressed)
        }
    }
    Column(input.chartCard().padding(padding)) {
        Text(
            stringResource(R.string.trend_peak, AmountRules.display(peak)),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall.tabularNumbers()
        )
        rows.getOrNull(index)?.let { Marker(it, dayPosition(index, rows.size)) }
        Canvas(Modifier.fillMaxWidth().height(170.dp)) {
            val points = rows.mapIndexed { i, row ->
                Offset(
                    size.width * dayPosition(i, rows.size),
                    size.height * (1f - LINE_INSET - SPAN * row.amountFen / peak)
                )
            }
            drawTrend(points, index, colors.primary, colors.outline, warm.card)
        }
        val spacing = if (ticks == 1) Arrangement.Center else Arrangement.SpaceBetween
        Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing) {
            val step = rows.lastIndex.toFloat() / (ticks - 1).coerceAtLeast(1)
            repeat(ticks) { tick ->
                val i = (tick * step).roundToInt()
                Text(
                    stringResource(R.string.day, rows[i].date.dayOfMonth),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.tabularNumbers()
                )
            }
        }
    }
}

@Composable
private fun Marker(row: DailyExpense, position: Float) {
    val amount = AmountRules.display(row.amountFen)
    Text(
        stringResource(R.string.trend_marker, row.date.dayOfMonth, amount),
        Modifier.layout { measurable, constraints ->
            val label = measurable.measure(constraints)
            val width = constraints.maxWidth
            val x = (width * position - label.width / 2f).roundToInt()
            layout(width, label.height) { label.place(x.coerceIn(0, width - label.width), 0) }
        }.background(LocalAccountBookColors.current.highlight, CircleShape).padding(10.dp, 4.dp),
        style = MaterialTheme.typography.labelMedium.tabularNumbers(),
        color = MaterialTheme.colorScheme.onSecondaryContainer
    )
}

private fun DrawScope.drawTrend(
    points: List<Offset>,
    index: Int,
    line: Color,
    grid: Color,
    card: Color
) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    val baseline = size.height * (1f - LINE_INSET)
    listOf(size.height * LINE_INSET, center.y, baseline).forEach { y ->
        drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dash)
    }
    val path = Path().apply {
        moveTo(points.first().x, points.first().y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
    }
    val area = Path().apply {
        addPath(path)
        lineTo(points.last().x, baseline)
        lineTo(points.first().x, baseline)
        close()
    }
    drawPath(area, Brush.verticalGradient(listOf(line.copy(alpha = AREA_ALPHA), Color.Transparent)))
    val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, line, style = stroke)
    points.filter { it.y < baseline }.forEach { drawCircle(line, 3.dp.toPx(), it) }
    points.getOrNull(index)?.let { point ->
        val bottom = Offset(point.x, baseline)
        drawLine(line, Offset(point.x, 0f), bottom, 1.dp.toPx(), pathEffect = dash)
        drawCircle(line.copy(alpha = AREA_ALPHA), 10.dp.toPx(), point)
        drawCircle(line, 6.dp.toPx(), point)
        drawCircle(card, 3.dp.toPx(), point)
    }
}

private const val AREA_ALPHA = 0.28f

private fun dayPosition(index: Int, count: Int) =
    if (count == 1) CENTER_FRACTION else LINE_INSET + SPAN * index / (count - 1)

internal fun dayIndex(x: Float, width: Int, count: Int): Int {
    val position = (x / width - LINE_INSET) / (1f - 2 * LINE_INSET)
    return (position.coerceIn(0f, 1f) * (count - 1)).roundToInt()
}
