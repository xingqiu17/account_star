package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import java.time.LocalDate
import java.time.YearMonth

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
    var trend by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(handle, month, today) { model.show(handle, month, today) }
    Column(Modifier.fillMaxSize()) {
        ChartTabs(trend) { trend = it }
        val data = state?.takeIf { it.month == month }
        when {
            failed -> Retry(R.string.read_error) { model.show(handle, month, today) }

            data == null -> Loading()

            data.ring.totalFen == 0L -> Text(
                stringResource(R.string.no_expenses),
                Modifier.padding(24.dp)
            )

            else -> key(month.toString()) {
                val holder = rememberSaveableStateHolder()
                holder.SaveableStateProvider(trend) {
                    if (trend) Trend(data, model, search) else Ranking(data, today, model, search)
                }
            }
        }
    }
}

@Composable
private fun ChartTabs(trend: Boolean, select: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        listOf(R.string.category_share, R.string.daily_trend).forEach { label ->
            val daily = label == R.string.daily_trend
            val active = trend == daily
            val colors = MaterialTheme.colorScheme
            val fill = if (active) colors.primary else colors.surface
            val ink = if (active) colors.onPrimary else colors.onSurface
            TextButton(
                onClick = { select(daily) },
                modifier = Modifier.weight(1f).background(fill).semantics { selected = active }
            ) { Text(stringResource(label), color = ink) }
        }
    }
}

@Composable
private fun Ranking(
    state: ChartState,
    today: LocalDate,
    model: ChartViewModel,
    search: (ExpenseFilter) -> Unit
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item { Donut(state.ring, state.sector, model::sector) }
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
        }
    }
}

@Composable
private fun RankingRow(share: CategoryShare, state: ChartState, open: () -> Unit) {
    val ring = state.ring
    val sector = ring.sectors.find { it.category?.id == share.category.id } ?: ring.sectors.last()
    val active = sector == state.sector
    val colors = MaterialTheme.colorScheme
    val fill = if (active) colors.primary.copy(alpha = 0.25f) else colors.surface
    Row(
        Modifier.fillMaxWidth().background(fill).clickable(onClick = open)
            .semantics { selected = active }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Spacer(Modifier.size(10.dp).background(sectorColor(ring, sector)))
        CategoryIcon(share.category)
        Column(Modifier.weight(1f)) {
            Text(share.category.name)
            Text(percentage(share.amountFen, ring.totalFen))
        }
        Text(AmountRules.display(share.amountFen), Modifier.weight(1f))
    }
}

@Composable
private fun Trend(state: ChartState, model: ChartViewModel, search: (ExpenseFilter) -> Unit) {
    val trend = state.trend
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Text(
                stringResource(
                    R.string.trend_totals,
                    AmountRules.display(trend.totalFen),
                    AmountRules.display(trend.averageFen)
                ),
                Modifier.padding(vertical = 12.dp)
            )
            TrendLine(trend.days, state.date, model::day)
            state.selectedDay?.let { DayControls(it, trend.days.size, model::move, search) }
        }
        items(trend.days.filter { it.amountFen > 0 }, key = { it.date.toString() }) { row ->
            Text(
                dayLabel(row),
                Modifier.fillMaxWidth().clickable { model.day(row.date.dayOfMonth - 1) }
                    .semantics { selected = state.date == row.date }.padding(vertical = 16.dp)
            )
        }
    }
}

@Composable
private fun dayLabel(row: DailyExpense) = stringResource(
    R.string.day_details,
    row.date.toString(),
    row.count,
    AmountRules.display(row.amountFen)
)

@Composable
private fun DayControls(
    row: DailyExpense,
    length: Int,
    move: (Int) -> Unit,
    search: (ExpenseFilter) -> Unit
) {
    Text(dayLabel(row))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { move(-1) }, enabled = row.date.dayOfMonth > 1) {
            Text(stringResource(R.string.previous_day))
        }
        Button(
            onClick = { search(ExpenseFilter(startDate = row.date, endDate = row.date)) },
            enabled = row.amountFen > 0
        ) { Text(stringResource(R.string.view_details)) }
        TextButton(onClick = { move(1) }, enabled = row.date.dayOfMonth < length) {
            Text(stringResource(R.string.next_day))
        }
    }
}
