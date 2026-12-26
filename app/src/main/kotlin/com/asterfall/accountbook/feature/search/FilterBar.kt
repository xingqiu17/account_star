package com.asterfall.accountbook.feature.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Panel { DATES, CATEGORIES }
private enum class Endpoint { START, END }

internal fun hasActiveFilter(filter: ExpenseFilter): Boolean = filter != ExpenseFilter()

internal data class DateChip(val label: String, val spoken: String)

private const val CENTURY = 100

internal class DateChipFormatter(private val text: (Int) -> String) {
    private fun LocalDate.render(pattern: Int) =
        format(DateTimeFormatter.ofPattern(text(pattern), Locale.ROOT))

    fun formatDateChip(start: LocalDate?, end: LocalDate?, today: LocalDate): DateChip {
        val date = start ?: end ?: return text(R.string.filter_dates).let { DateChip(it, it) }
        val current = date.year == today.year
        val single = date.render(if (current) R.string.chip_current else R.string.chip_full)
        return when {
            start == null || end == null -> {
                val template = text(if (start == null) R.string.chip_until else R.string.chip_from)
                DateChip(template.format(single), template.format(date))
            }

            start == end -> DateChip(single, date.toString())

            else -> DateChip(
                rangeLabel(start, end, current, single),
                text(R.string.date_range).format(start, end)
            )
        }
    }

    private fun rangeLabel(start: LocalDate, end: LocalDate, current: Boolean, single: String) =
        when {
            start.year != end.year -> {
                val pattern = if (start.year / CENTURY == end.year / CENTURY) {
                    R.string.chip_short_year
                } else {
                    R.string.chip_full
                }
                text(R.string.chip_range).format(start.render(pattern), end.render(pattern))
            }

            current -> text(R.string.chip_current_range)
                .format(single, end.render(R.string.chip_current))

            else -> text(R.string.chip_range).format(single, end.render(R.string.chip_month_day))
        }
}

@Composable
internal fun FilterHost(
    filter: ExpenseFilter,
    today: LocalDate,
    model: SearchViewModel,
    reset: (() -> Unit)?,
    content: @Composable (@Composable () -> Unit) -> Unit
) {
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    content {
        FilterBar(filter, today, reset) {
            if (it == Panel.CATEGORIES) model.loadOptions()
            panel = it
        }
    }
    panel?.let { active ->
        val close = { panel = null }
        AccountBookBottomSheet(close) {
            when (active) {
                Panel.DATES -> Dates(filter, today, close, model::dates)
                Panel.CATEGORIES -> Categories(filter, model, close)
            }
        }
    }
}

@Composable
private fun FilterBar(
    filter: ExpenseFilter,
    today: LocalDate,
    reset: (() -> Unit)?,
    open: (Panel) -> Unit
) {
    val focus = LocalFocusManager.current
    val dates = DateChipFormatter(LocalResources.current::getString)
        .formatDateChip(filter.startDate, filter.endDate, today)
    val categories = if (filter.categoryIds.isEmpty()) {
        stringResource(R.string.filter_categories)
    } else {
        stringResource(R.string.filter_count, filter.categoryIds.size)
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(dates.label, filter.startDate != null || filter.endDate != null, dates.spoken) {
            focus.clearFocus()
            open(Panel.DATES)
        }
        FilterChip(categories, filter.categoryIds.isNotEmpty()) {
            focus.clearFocus()
            open(Panel.CATEGORIES)
        }
        if (reset != null) SearchButton(R.string.filter_reset, reset)
    }
}

@Composable
private fun FilterChip(text: String, active: Boolean, spoken: String? = null, click: () -> Unit) {
    val warm = LocalAccountBookColors.current
    val color = MaterialTheme.colorScheme
    TextButton(
        onClick = click,
        modifier = Modifier.heightIn(min = 48.dp).semantics { selected = active },
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (active) warm.highlight else warm.card,
            contentColor = if (active) color.onSecondaryContainer else color.onSurface
        ),
        border = BorderStroke(1.dp, if (active) color.primary else warm.divider),
        contentPadding = PaddingValues(10.dp, 6.dp)
    ) {
        if (active) {
            Icon(
                painterResource(R.drawable.ic_action_check),
                null,
                Modifier.size(16.dp),
                color.secondary
            )
        }
        Text(
            text,
            modifier = if (spoken == null) {
                Modifier
            } else {
                Modifier.clearAndSetSemantics { contentDescription = spoken }
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            fontWeight = if (active) FontWeight.SemiBold else null
        )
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
        FlowRow(
            Modifier.fillMaxWidth(),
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

        is Load.Data -> CategoryGrid(Modifier.heightIn(max = 420.dp)) {
            items(rows.value, key = { it.id }) { item ->
                Option(item, item.id in ids) { ids = toggleCategory(ids, item.id) }
            }
        }
    }
}

internal fun toggleCategory(ids: List<Long>, id: Long): List<Long> =
    if (id in ids) ids - id else ids + id

@Composable
private fun Option(item: Category, active: Boolean, toggle: () -> Unit) {
    val name = if (item.isEnabled) {
        item.name
    } else {
        stringResource(R.string.disabled_category, item.name)
    }
    CategoryGridTile(item, active, name, toggle)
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
