package com.asterfall.accountbook.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.LedgerDetail
import com.asterfall.accountbook.feature.ledger.Load
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.feature.ledger.rememberGroupedRows
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate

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
    val requester = remember { FocusRequester() }
    var focus by rememberSaveable { mutableStateOf(initial == ExpenseFilter()) }
    LaunchedEffect(handle) {
        model.attach(handle, initial)
        if (focus) {
            requester.requestFocus()
            focus = false
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        SearchBar(filter.keyword, requester, back, model::keyword)
        FilterBar(filter, today, model)
        error?.let { SearchError(it) }
        feed?.let { current ->
            key(current) { Matches(current, model::retry, model::reset, edit) }
        }
    }
}

@Composable
private fun SearchBar(
    keyword: String,
    requester: FocusRequester,
    back: () -> Unit,
    change: (String) -> Unit
) {
    val focus = LocalFocusManager.current
    val fill = LocalAccountBookColors.current.mutedSurface
    Row(
        Modifier.fillMaxWidth().padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = back) {
            Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
        }
        TextField(
            keyword,
            change,
            modifier = Modifier.weight(1f).focusRequester(requester),
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = fill,
                unfocusedContainerColor = fill,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = MaterialTheme.colorScheme.secondary
            ),
            placeholder = { Text(stringResource(R.string.search_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            trailingIcon = {
                if (keyword.isNotEmpty()) {
                    IconButton(onClick = { change("") }) {
                        Icon(
                            painterResource(R.drawable.ic_action_clear_circle),
                            stringResource(R.string.clear_name),
                            Modifier.size(20.dp)
                        )
                    }
                }
            }
        )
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
        colors = ButtonDefaults.textButtonColors(
            containerColor = LocalAccountBookColors.current.mutedSurface
        ),
        contentPadding = PaddingValues(12.dp, 6.dp)
    ) {
        Text(
            stringResource(label),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
internal fun Matches(feed: SearchFeed, retry: () -> Unit, reset: () -> Unit, edit: (Long) -> Unit) {
    val pages = feed.pages.collectAsLazyPagingItems()
    val summary by feed.summary.collectAsStateWithLifecycle()
    val days by feed.daily.collectAsStateWithLifecycle()
    val grouped = rememberGroupedRows(pages)
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = width < 340.dp || density.fontScale > 1.2f
    val refresh = pages.loadState.refresh
    val append = pages.loadState.append
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = LocalAccountBookColors.current.card
    ) {
        when (val result = summary) {
            Load.Failed -> Retry(R.string.summary_error, retry)

            Load.Loading -> Loading()

            is Load.Data -> Text(
                stringResource(
                    R.string.expense_summary,
                    result.value.count,
                    AmountRules.display(result.value.totalFen)
                ),
                Modifier.padding(16.dp, 12.dp),
                style = MaterialTheme.typography.titleMedium.tabularNumbers()
            )
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        val (rows, groups) = grouped.value
        if (refresh is LoadState.Error) {
            item { Retry(R.string.read_error, pages::retry) }
        } else if (rows.isEmpty()) {
            item { EmptyMatches(refresh, reset) }
        }
        groups.forEach { range ->
            val date = rows[range.first].date
            stickyHeader(key = date.toString(), contentType = "day") {
                MatchHeader(days, date, retry)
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
private fun MatchHeader(days: Load<Map<LocalDate, Long>>, date: LocalDate, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
        when (days) {
            Load.Failed -> Retry(R.string.summary_error, retry)

            Load.Loading -> Text(date.toString())

            is Load.Data -> {
                val total = days.value[date]
                val label = total?.let {
                    stringResource(R.string.expense_day, date.toString(), AmountRules.display(it))
                }
                Text(
                    label ?: date.toString(),
                    style = MaterialTheme.typography.bodyMedium.tabularNumbers()
                )
            }
        }
    }
}

@Composable
private fun EmptyMatches(refresh: LoadState, reset: () -> Unit) {
    if (refresh is LoadState.Loading) {
        Loading()
    } else {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.no_matches))
            SearchButton(R.string.reset_filters, reset)
        }
    }
}
