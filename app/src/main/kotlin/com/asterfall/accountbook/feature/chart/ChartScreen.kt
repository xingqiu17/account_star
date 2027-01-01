package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.component.PillSwitch
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

internal fun chartPageEmpty(page: Int, ringTotal: Long, trendTotal: Long): Boolean =
    if (page == 1) trendTotal == 0L else ringTotal == 0L

@Composable
internal fun ChartScreen(
    handle: LedgerHandle,
    month: YearMonth,
    today: LocalDate,
    search: (ExpenseFilter) -> Unit
) {
    val model: ChartViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val failed by model.failed.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val motionDisabled = rememberMotionDisabled()
    LaunchedEffect(handle, month, today) { model.show(handle, month, today) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Box(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            PillSwitch(
                R.string.category_share,
                R.string.daily_trend,
                pagerState.targetPage == 1,
                select = { trend ->
                    val page = if (trend) 1 else 0
                    scope.launch {
                        if (motionDisabled) {
                            pagerState.scrollToPage(page)
                        } else {
                            pagerState.animateScrollToPage(page)
                        }
                    }
                }
            )
        }
        val data = state?.takeIf { it.month == month }
        when {
            failed -> Retry(R.string.read_error) { model.show(handle, month, today) }

            data == null -> Loading()

            else -> key(month.toString()) {
                // Pager 按页保存各自的 LazyColumn 状态，切月只重建内容。
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    val empty = chartPageEmpty(page, data.ring.totalFen, data.trend.totalFen)
                    when {
                        empty -> Box(Modifier.fillMaxSize()) {
                            Text(
                                stringResource(R.string.no_expenses),
                                Modifier.fillMaxWidth().chartCard().padding(32.dp),
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        page == 1 -> Trend(data, model, search)

                        else -> Ranking(data, today, model, search) {
                            pagerState.isScrollInProgress
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.chartCard(active: Boolean = false): Modifier {
    val warm = LocalAccountBookColors.current
    val shape = RoundedCornerShape(14.dp)
    val edge = if (active) MaterialTheme.colorScheme.primary else Color.Transparent
    val fill = if (active) warm.highlight else warm.card
    return clip(shape).background(fill).border(1.dp, edge, shape)
}

@Composable
internal fun ChartAmount(
    fen: Long,
    size: TextUnit,
    modifier: Modifier = Modifier,
    alignment: TextAlign = TextAlign.End
) {
    BasicText(
        AmountRules.display(fen),
        modifier,
        style = MaterialTheme.typography.bodyLarge.tabularNumbers().copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            textAlign = alignment,
            lineHeight = TextUnit.Unspecified
        ),
        autoSize = TextAutoSize.StepBased(minFontSize = 1.sp, maxFontSize = size),
        maxLines = 1
    )
}

@Composable
private fun Ranking(
    state: ChartState,
    today: LocalDate,
    model: ChartViewModel,
    search: (ExpenseFilter) -> Unit,
    moving: () -> Boolean
) {
    IconList(Modifier.fillMaxSize(), moving = moving) {
        item {
            Column(
                Modifier.fillMaxWidth().chartCard().padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Donut(state.ring, state.sector, model::sector)
                RingLegend.Content(state.ring, state.sector, model::sector)
            }
        }
        items(state.ring.ranking, key = { it.category.id }) { share ->
            RankingRow(share, state) {
                search(
                    ExpenseFilter(
                        startDate = state.month.atDay(1),
                        endDate = minOf(today, state.month.atEndOfMonth()),
                        categoryIds = setOf(share.category.id)
                    )
                )
            }
            HorizontalDivider(color = LocalAccountBookColors.current.divider)
        }
    }
}

@Composable
private fun RankingRow(share: CategoryShare, state: ChartState, open: () -> Unit) {
    val ring = state.ring
    val sector = ring.sectors.find { it.category?.id == share.category.id } ?: ring.sectors.last()
    val active = sector == state.sector
    val tint = sectorColor(ring, sector)
    val warm = LocalAccountBookColors.current
    val shape = RoundedCornerShape(14.dp)
    val frame = if (active) {
        Modifier.background(warm.highlight).border(1.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        Modifier
    }
    Row(
        Modifier.fillMaxWidth().clip(shape).then(frame).clickable(onClick = open)
            .semantics { selected = active }.padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CategoryIcon(share.category)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(8.dp).background(tint, CircleShape))
                Text(
                    share.category.name,
                    Modifier.weight(1f).padding(horizontal = 5.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    percentage(share.amountFen, ring.totalFen),
                    style = MaterialTheme.typography.labelMedium.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(Modifier.fillMaxWidth().height(6.dp).background(warm.mutedSurface, CircleShape)) {
                val fraction = share.amountFen.toFloat() / ring.totalFen
                Spacer(Modifier.fillMaxWidth(fraction).height(6.dp).background(tint, CircleShape))
            }
        }
        ChartAmount(share.amountFen, 17.sp, Modifier.weight(0.75f))
        Icon(
            painterResource(R.drawable.ic_action_chevron_right),
            null,
            Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
    }
}

@Composable
private fun Trend(state: ChartState, model: ChartViewModel, search: (ExpenseFilter) -> Unit) {
    val trend = state.trend
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(Modifier.weight(1f), R.string.month_expense, trend.totalFen)
                Metric(Modifier.weight(1f), R.string.daily_average, trend.averageFen)
            }
        }
        item { TrendLine(trend.days, state.date, model::day) }
        item {
            state.selectedDay?.let { DayControls(it, trend.days.size, model::move, search) }
        }
        items(trend.days.filter { it.amountFen > 0 }, key = { it.date.toString() }) { row ->
            val active = state.date == row.date
            DayRow(
                row,
                Modifier.chartCard(active).clickable { model.day(row.date.dayOfMonth - 1) }
                    .semantics { selected = active }.padding(14.dp)
            )
        }
    }
}

@Composable
private fun Metric(modifier: Modifier, label: Int, amount: Long) {
    Column(
        modifier.chartCard().semantics(mergeDescendants = true) {}.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(stringResource(label), fontSize = 13.sp, color = muted)
        ChartAmount(amount, 20.sp, alignment = TextAlign.Start)
    }
}

@Composable
private fun DayRow(row: DailyExpense, modifier: Modifier = Modifier) {
    val spoken = stringResource(
        R.string.day_details,
        row.date.toString(),
        row.count,
        AmountRules.display(row.amountFen)
    )
    Row(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.date.toString(),
                style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(R.string.expense_count, row.count),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ChartAmount(row.amountFen, 18.sp, Modifier.weight(1f))
    }
}

@Composable
private fun DayControls(
    row: DailyExpense,
    length: Int,
    move: (Int) -> Unit,
    search: (ExpenseFilter) -> Unit
) {
    Column(Modifier.chartCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DayRow(row)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val padding = PaddingValues(horizontal = 4.dp)
            val ink = MaterialTheme.colorScheme.onSurface
            val navigation = ButtonDefaults.textButtonColors(contentColor = ink)
            TextButton(
                onClick = { move(-1) },
                enabled = row.date.dayOfMonth > 1,
                colors = navigation,
                modifier = Modifier.weight(1f),
                contentPadding = padding
            ) {
                Icon(painterResource(R.drawable.ic_action_chevron_left), null, Modifier.size(16.dp))
                Text(stringResource(R.string.previous_day))
            }
            Button(
                onClick = { search(ExpenseFilter(startDate = row.date, endDate = row.date)) },
                enabled = row.amountFen > 0,
                modifier = Modifier.weight(1.2f),
                contentPadding = padding
            ) { Text(stringResource(R.string.view_details)) }
            TextButton(
                onClick = { move(1) },
                enabled = row.date.dayOfMonth < length,
                colors = navigation,
                modifier = Modifier.weight(1f),
                contentPadding = padding
            ) {
                Text(stringResource(R.string.next_day))
                val right = painterResource(R.drawable.ic_action_chevron_right)
                Icon(right, null, Modifier.size(16.dp))
            }
        }
    }
}
