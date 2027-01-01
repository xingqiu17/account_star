package com.asterfall.accountbook.feature.ledger

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun MonthPicker(
    selected: YearMonth,
    current: YearMonth,
    onDismiss: () -> Unit,
    select: (YearMonth) -> Unit
) {
    var year by remember { mutableIntStateOf(selected.year) }
    AccountBookBottomSheet(onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton(onClick = { year-- }, enabled = year > LedgerCalendar.FIRST_DATE.year) {
                    Icon(
                        painterResource(R.drawable.ic_action_chevron_left),
                        stringResource(R.string.prev_year)
                    )
                }
                Text(
                    stringResource(R.string.year, year),
                    style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = { year++ }, enabled = year < current.year) {
                    Icon(
                        painterResource(R.drawable.ic_action_chevron_right),
                        stringResource(R.string.next_year)
                    )
                }
            }
            for (months in (1..12).chunked(4)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    months.forEach { number ->
                        val month = YearMonth.of(year, number)
                        val active = month == selected
                        MonthCard(Modifier.weight(1f), number, active, month <= current) {
                            select(month)
                        }
                    }
                }
            }
            FilledTonalButton(onClick = { select(current) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.back_month))
            }
        }
    }
}

@Composable
private fun MonthCard(
    modifier: Modifier,
    number: Int,
    active: Boolean,
    enabled: Boolean,
    select: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = select,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).semantics { selected = active },
        shape = RoundedCornerShape(14.dp),
        color = if (active) colors.primary else LocalAccountBookColors.current.mutedSurface
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.month_short, number),
                color = when {
                    !enabled -> colors.onSurface.copy(alpha = 0.38f)
                    active -> colors.onPrimary
                    else -> colors.onSurface
                },
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
internal fun Loading() {
    Text(stringResource(R.string.loading), Modifier.padding(20.dp))
}

@Composable
internal fun Retry(message: Int, retry: () -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(message), Modifier.weight(1f))
        TextButton(onClick = retry) {
            Text(stringResource(R.string.retry), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun Summary(load: Load<LedgerTotals>, landscape: Painter, retry: () -> Unit) {
    val total = (load as? Load.Data)?.value
    val expense = total?.let { AmountRules.display(it.expenseFen) }.orEmpty()
    val income = total?.let { AmountRules.display(it.incomeFen) }.orEmpty()
    val balance = total?.let { AmountRules.display(it.balanceFen) }.orEmpty()
    // 长数字或放大字体会延伸到山景上方，减淡背景以保持对比度。
    val quiet = total == null || LocalDensity.current.fontScale > 1.2f ||
        maxOf(expense.length, income.length, balance.length) > 9
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
            .ledgerLandscape(landscape, quiet)
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)
    ) {
        when (load) {
            Load.Loading -> Loading()

            Load.Failed -> Retry(R.string.summary_error, retry)

            is Load.Data -> {
                Text(stringResource(R.string.month_expense), color = headerInk, fontSize = 13.sp)
                Text(
                    expense,
                    style = MaterialTheme.typography.headlineLarge.tabularNumbers(),
                    color = headerInk,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 42.sp,
                    letterSpacing = (-1).sp,
                    lineHeight = 50.sp
                )
                SummaryMetrics(income, balance)
            }
        }
    }
}

@Composable
private fun SummaryMetrics(income: String, balance: String) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.2f ||
            maxOf(income.length, balance.length) > 12
        ) {
            Column {
                Metric(R.string.income, income)
                Metric(R.string.balance, balance)
            }
        } else {
            Row {
                Box(Modifier.weight(0.82f).padding(end = 8.dp)) { Metric(R.string.income, income) }
                Box(Modifier.weight(1f)) { Metric(R.string.balance, balance) }
            }
        }
    }
}

@Composable
private fun Metric(label: Int, amount: String) {
    Column {
        Text(stringResource(label), color = headerInk, fontSize = 13.sp)
        Text(
            amount,
            style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
            color = headerInk,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun DayHeader(
    date: LocalDate,
    today: LocalDate,
    dayTotals: Load<LedgerTotals?>,
    retry: () -> Unit
) {
    val title = when (date) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.CHINA)
    }
    val day = stringResource(R.string.day_label, date.monthValue, date.dayOfMonth)
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.background).heightIn(min = 48.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlowRow(
            Modifier.weight(0.9f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(day, fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        FlowRow(
            Modifier.weight(1.1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
        ) {
            when (dayTotals) {
                Load.Failed -> Retry(R.string.summary_error, retry)

                Load.Loading -> Unit

                is Load.Data -> dayTotals.value?.let { total ->
                    if (total.expenseFen > 0) DailyAmount(R.string.expense, total.expenseFen)
                    if (total.incomeFen > 0) DailyAmount(R.string.income, total.incomeFen)
                }
            }
        }
    }
}

@Composable
private fun DailyAmount(label: Int, fen: Long) {
    Text(
        stringResource(R.string.day_amount, stringResource(label), AmountRules.display(fen)),
        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp
    )
}

internal class DeleteAnchor(
    private val margin: Int,
    private val gap: Int,
    private val pager: LedgerMonthPager? = null,
    val remove: (Long) -> Unit
) {
    var viewport = Rect.Zero
    var layout: LayoutCoordinates? = null
    var dismissToken by mutableIntStateOf(0)
        private set
    val rowBlocked get() = pager?.tapBlocked == true || pager?.transition != null

    fun dismiss() {
        dismissToken++
    }

    fun provider(touch: IntOffset?) = object : PopupPositionProvider {
        private val bounds = layout?.takeIf { it.isAttached }?.boundsInWindow() ?: viewport

        override fun calculatePosition(
            anchorBounds: IntRect,
            windowSize: IntSize,
            layoutDirection: LayoutDirection,
            popupContentSize: IntSize
        ): IntOffset {
            val left = bounds.left.toInt() + margin
            val right = bounds.right.toInt() - margin - popupContentSize.width
            val x = (touch?.x ?: anchorBounds.center.x) - popupContentSize.width / 2
            val top = bounds.top.toInt()
            val bottom = bounds.bottom.toInt()
            val height = popupContentSize.height
            val above = (touch?.y ?: anchorBounds.top) - gap
            val below = (touch?.y ?: anchorBounds.bottom) + gap
            val y = when {
                above - top >= height -> above - height
                bottom - below >= height -> below
                above - top >= bottom - below -> above - height
                else -> below
            }
            return IntOffset(
                x.coerceIn(left, right.coerceAtLeast(left)),
                y.coerceIn(top, (bottom - height).coerceAtLeast(top))
            )
        }
    }
}

@Composable
internal fun LedgerDetail(
    row: Transaction,
    compact: Boolean,
    edit: (Long) -> Unit,
    anchor: DeleteAnchor? = null
) {
    val income = row.category.type == TransactionType.INCOME
    val resources = LocalResources.current
    val spoken = remember(row, resources.configuration.locales) {
        resources.getString(
            R.string.row_spoken,
            row.date.toString(),
            row.name,
            row.category.name,
            resources.getString(if (income) R.string.income else R.string.expense),
            AmountRules.display(row.amount.fen)
        )
    }
    InteractiveRow(row.id, spoken, edit, anchor) {
        val amount = remember(row.amount, row.category.type) {
            AmountRules.detail(row.amount, row.category.type)
        }
        val amountStyle = MaterialTheme.typography.bodyLarge.tabularNumbers().copy(
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium
        )
        val green = LocalAccountBookColors.current.income
        val ink = if (income) green else MaterialTheme.colorScheme.onSurface
        val stacked = compact || amount.length > 12
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryIcon(row.category)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        row.name,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        row.category.name,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!stacked) Text(amount, color = ink, style = amountStyle)
            }
            if (stacked) {
                Text(amount, Modifier.align(Alignment.End), color = ink, style = amountStyle)
            }
        }
    }
    HorizontalDivider(
        Modifier.padding(start = 72.dp, end = 20.dp),
        color = LocalAccountBookColors.current.divider
    )
}
