package com.asterfall.accountbook.feature.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.LedgerDetail
import com.asterfall.accountbook.feature.ledger.Load
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.feature.ledger.rememberGroupedRows
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate

private val shortHeight = 240.dp
private val largeTextHeight = 320.dp
private const val LARGE_TEXT_SCALE = 1.2f

internal fun scrollFilters(height: Dp, fontScale: Float): Boolean =
    height < shortHeight || (height < largeTextHeight && fontScale > LARGE_TEXT_SCALE)

@Composable
internal fun SearchScreen(
    handle: LedgerHandle,
    initial: ExpenseFilter,
    today: LocalDate,
    back: () -> Unit,
    edit: (Long) -> Unit
) {
    val model: SearchViewModel = hiltViewModel()
    val filter by model.filter.collectAsStateWithLifecycle()
    val feed by model.feed.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val reset: (() -> Unit)? = if (hasActiveFilter(filter)) {
        {
            focus.clearFocus()
            model.reset()
        }
    } else {
        null
    }
    LaunchedEffect(handle) { model.attach(handle, initial) }
    Column(Modifier.fillMaxSize()) {
        SearchBar(filter.keyword, back, model::keyword)
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding().imePadding()
        ) {
            val short = scrollFilters(maxHeight, LocalDensity.current.fontScale)
            FilterHost(filter, today, model, reset) { filters ->
                Column {
                    if (!short) filters()
                    val current = feed
                    if (current == null) {
                        LazyColumn {
                            if (short) item(key = "filters") { filters() }
                            error?.let { failure -> item(key = "error") { SearchError(failure) } }
                        }
                    } else {
                        key(current) { Matches(current, if (short) filters else null, reset, edit) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(keyword: String, back: () -> Unit, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val warm = LocalAccountBookColors.current
    val color = MaterialTheme.colorScheme
    val gradient = Brush.linearGradient(listOf(warm.headerStart, warm.headerEnd))
    val shape = RoundedCornerShape(16.dp)
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .background(gradient, RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = 4.dp, bottom = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = back) {
            Icon(
                painterResource(R.drawable.ic_action_back),
                stringResource(R.string.back),
                tint = warm.headerInk
            )
        }
        BasicTextField(
            keyword,
            change,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .onFocusChanged { focused = it.isFocused }
                .background(color.surfaceContainerLowest, shape)
                .border(1.5.dp, if (focused) color.secondary else warm.divider, shape),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = color.onSurface),
            cursorBrush = SolidColor(color.secondary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { SearchContent(keyword, change, it) }
        )
    }
}

@Composable
private fun SearchContent(
    keyword: String,
    change: (String) -> Unit,
    input: @Composable () -> Unit
) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_action_search), null, Modifier.size(18.dp), tint)
        Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
            if (keyword.isEmpty()) {
                Text(stringResource(R.string.search_hint), color = tint, maxLines = 1)
            }
            input()
        }
        if (keyword.isNotEmpty()) {
            IconButton(onClick = { change("") }) {
                Icon(
                    painterResource(R.drawable.ic_action_clear_circle),
                    stringResource(R.string.clear_name),
                    Modifier.size(20.dp),
                    tint
                )
            }
        }
    }
}

@Composable
private fun SearchError(error: AppError) {
    val label = when (error) {
        AppError.INVALID_DATE -> R.string.date_order
        AppError.NAME_TOO_LONG -> R.string.name_long
        else -> R.string.name_invalid
    }
    Text(stringResource(label), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun SearchButton(label: Int, action: () -> Unit) {
    TextButton(
        onClick = action,
        modifier = Modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.textButtonColors(
            containerColor = LocalAccountBookColors.current.mutedSurface
        ),
        contentPadding = PaddingValues(12.dp, 6.dp)
    ) {
        Text(
            stringResource(label),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2
        )
    }
}

@Composable
internal fun Matches(
    feed: SearchFeed,
    filters: (@Composable () -> Unit)?,
    reset: (() -> Unit)?,
    edit: (Long) -> Unit
) {
    val pages = feed.pages.collectAsLazyPagingItems()
    val summary by feed.summary.collectAsStateWithLifecycle()
    val days by feed.daily.collectAsStateWithLifecycle()
    val grouped = rememberGroupedRows(pages)
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = width < 340.dp || density.fontScale > 1.2f
    val refresh = pages.loadState.refresh
    val append = pages.loadState.append
    IconList(Modifier.fillMaxSize()) {
        if (filters != null) item(key = "filters") { filters() }
        item(key = "summary") { SummaryBar(summary, feed::retrySummary) }
        val (rows, groups) = grouped.value
        if (refresh is LoadState.Error) {
            item { Retry(R.string.read_error, pages::retry) }
        } else if (rows.isEmpty()) {
            item { EmptyMatches(refresh, reset) }
        }
        groups.forEach { range ->
            val date = rows[range.first].date
            if (filters == null) {
                stickyHeader(key = date.toString(), contentType = "day") {
                    MatchHeader(days, date, compact, feed::retryDaily)
                }
            } else {
                item(key = date.toString(), contentType = "day") {
                    MatchHeader(days, date, compact, feed::retryDaily)
                }
            }
            items(
                count = range.last - range.first + 1,
                key = { rows[range.first + it].id },
                contentType = { "detail" }
            ) { index ->
                val position = range.first + index
                if (pages.itemSnapshotList.items === rows && position < pages.itemCount) {
                    pages[position]
                }
                LedgerDetail(rows[position], compact, edit)
            }
        }
        if (append is LoadState.Error) item { Retry(R.string.more_error, pages::retry) }
        if (append is LoadState.Loading) item { Loading() }
    }
}

@Composable
private fun SummaryBar(summary: Load<ExpenseSummary>, retry: () -> Unit) {
    val warm = LocalAccountBookColors.current
    val color = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = warm.card,
        border = BorderStroke(1.dp, warm.divider)
    ) {
        when (summary) {
            Load.Failed -> Retry(R.string.summary_error, retry)

            Load.Loading -> Loading()

            is Load.Data -> FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    stringResource(R.string.expense_count, summary.value.count),
                    Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                    fontSize = 13.sp,
                    color = color.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.expense),
                        Modifier.align(Alignment.CenterVertically),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Normal,
                        color = color.onSurfaceVariant
                    )
                    Text(
                        stringResource(
                            R.string.summary_yuan,
                            AmountRules.display(summary.value.totalFen)
                        ),
                        style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = color.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchHeader(
    days: Load<Map<LocalDate, Long>>,
    date: LocalDate,
    compact: Boolean,
    retry: () -> Unit
) {
    val warm = LocalAccountBookColors.current
    Column(Modifier.fillMaxWidth().background(warm.card)) {
        val amount = (days as? Load.Data)?.value?.get(date)?.let(AmountRules::display)
        val label = amount?.let { stringResource(R.string.expense_day, date.toString(), it) }
        FlowRow(
            Modifier.fillMaxWidth().padding(12.dp, 8.dp).clearAndSetSemantics {
                text = AnnotatedString(label ?: date.toString())
            },
            horizontalArrangement = Arrangement.SpaceBetween,
            maxItemsInEachRow = if (compact) 1 else 2
        ) {
            Text(date.toString(), fontWeight = FontWeight.SemiBold)
            if (amount != null) {
                Text(
                    stringResource(R.string.expense_amount, amount),
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers()
                )
            }
        }
        when (days) {
            Load.Failed -> Retry(R.string.summary_error, retry)
            Load.Loading -> Loading()
            is Load.Data -> Unit
        }
        HorizontalDivider(color = warm.divider)
    }
}

@Composable
private fun EmptyMatches(refresh: LoadState, reset: (() -> Unit)?) {
    if (refresh is LoadState.Loading) {
        Loading()
    } else {
        FlowRow(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.no_matches), Modifier.align(Alignment.CenterVertically))
            if (reset != null) SearchButton(R.string.reset_filters, reset)
        }
    }
}
