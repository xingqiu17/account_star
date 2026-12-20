package com.asterfall.accountbook.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.feature.entry.DateWheel
import com.asterfall.accountbook.feature.ledger.Load
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.feature.settings.CategoryChoice
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.LocalDate

private enum class Panel { DATES, CATEGORIES }
private enum class Endpoint { START, END }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterBar(filter: ExpenseFilter, today: LocalDate, model: SearchViewModel) {
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    val focus = LocalFocusManager.current
    val all = stringResource(R.string.all_values)
    val dates = if (filter.startDate == null && filter.endDate == null) {
        stringResource(R.string.filter_dates)
    } else {
        stringResource(R.string.date_range, filter.startDate ?: all, filter.endDate ?: all)
    }
    val categories = if (filter.categoryIds.isEmpty()) {
        stringResource(R.string.filter_categories)
    } else {
        stringResource(R.string.filter_count, filter.categoryIds.size)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp, 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(dates, filter.startDate != null || filter.endDate != null) {
            focus.clearFocus()
            panel = Panel.DATES
        }
        FilterChip(categories, filter.categoryIds.isNotEmpty()) {
            focus.clearFocus()
            model.loadOptions()
            panel = Panel.CATEGORIES
        }
        SearchButton(R.string.filter_reset, model::reset)
    }
    panel?.let { active ->
        val close = { panel = null }
        ModalBottomSheet(
            onDismissRequest = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            when (active) {
                Panel.DATES -> Dates(filter, today, close, model::dates)
                Panel.CATEGORIES -> Categories(filter, model, close)
            }
        }
    }
}

@Composable
private fun FilterChip(text: String, active: Boolean, click: () -> Unit) {
    val warm = LocalAccountBookColors.current
    val color = if (active) warm.highlight else warm.mutedSurface
    TextButton(
        onClick = click,
        modifier = Modifier.semantics { selected = active },
        colors = ButtonDefaults.textButtonColors(
            containerColor = color,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        contentPadding = PaddingValues(10.dp, 6.dp)
    ) {
        if (active) Icon(painterResource(R.drawable.ic_action_check), null, Modifier.size(16.dp))
        Text(text, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Dates(
    filter: ExpenseFilter,
    today: LocalDate,
    close: () -> Unit,
    apply: (LocalDate?, LocalDate?) -> Unit
) {
    var start by rememberSaveable { mutableStateOf(filter.startDate) }
    var end by rememberSaveable { mutableStateOf(filter.endDate) }
    var picking by rememberSaveable { mutableStateOf<Endpoint?>(null) }
    val valid = filter.copy(startDate = start, endDate = end).validDates(today)
    val first = today.withDayOfMonth(1)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val week = maxOf(today.minusDays(6), LedgerCalendar.FIRST_DATE)
            FilterChip(stringResource(R.string.last_week), start == week && end == today) {
                start = week
                end = today
            }
            FilterChip(stringResource(R.string.this_month), start == first && end == today) {
                start = first
                end = today
            }
            if (first > LedgerCalendar.FIRST_DATE) {
                val previous = first.minusMonths(1)
                val last = first.minusDays(1)
                FilterChip(stringResource(R.string.last_month), start == previous && end == last) {
                    start = previous
                    end = last
                }
            }
        }
        DateLimit(R.string.start_date, start, { picking = Endpoint.START }, { start = null })
        DateLimit(R.string.end_date, end, { picking = Endpoint.END }, { end = null })
        if (!valid) {
            Text(
                stringResource(R.string.date_order),
                color = MaterialTheme.colorScheme.error
            )
        }
        PanelActions(close, {
            start = null
            end = null
        }, valid) { apply(start, end) }
    }
    picking?.let { target ->
        val date = if (target == Endpoint.START) start else end
        DateWheel(date ?: today, today, { picking = null }) {
            if (target == Endpoint.START) start = it else end = it
            picking = null
        }
    }
}

@Composable
private fun DateLimit(label: Int, date: LocalDate?, pick: () -> Unit, clear: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val all = stringResource(R.string.all_values)
        Text(
            stringResource(label, date ?: all),
            Modifier.weight(1f).clickable(onClick = pick).padding(12.dp)
        )
        if (date != null) SearchButton(R.string.all_values, clear)
    }
}

@Composable
private fun Categories(filter: ExpenseFilter, model: SearchViewModel, close: () -> Unit) {
    var ids by rememberSaveable { mutableStateOf(filter.categoryIds.toList()) }
    val options by model.options.collectAsStateWithLifecycle()
    Text(stringResource(R.string.selected_count, ids.size), Modifier.padding(12.dp))
    PanelActions(close, { ids = emptyList() }, true) { model.select(ids.toSet()) }
    when (val rows = options) {
        Load.Failed -> Retry(R.string.read_error, model::loadOptions)

        Load.Loading -> Loading()

        is Load.Data -> LazyVerticalGrid(
            GridCells.Adaptive(76.dp),
            Modifier.heightIn(max = 420.dp)
        ) {
            items(rows.value, key = { it.id }) { item ->
                val active = item.id in ids
                Option(item, active) { ids = if (active) ids - item.id else ids + item.id }
            }
        }
    }
}

@Composable
private fun Option(item: Category, active: Boolean, toggle: () -> Unit) {
    CategoryChoice(Modifier, active, toggle) {
        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CategoryIcon(item)
            val name = if (item.isEnabled) {
                item.name
            } else {
                stringResource(R.string.disabled_category, item.name)
            }
            Text(name, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PanelActions(close: () -> Unit, clear: () -> Unit, valid: Boolean, apply: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        SearchButton(R.string.cancel, close)
        SearchButton(R.string.all_values, clear)
        Button(onClick = {
            apply()
            close()
        }, enabled = valid) { Text(stringResource(R.string.confirm)) }
    }
}
