package com.asterfall.accountbook.feature.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.feature.backup.CopyWarning
import com.asterfall.accountbook.feature.backup.ProtectionViewModel
import com.asterfall.accountbook.feature.chart.ChartScreen
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.LocalDate
import java.time.YearMonth

internal val headerColor @Composable get() = LocalAccountBookColors.current.headerStart
internal val headerInk @Composable get() = LocalAccountBookColors.current.headerInk

internal class MainActions(
    val handle: LedgerHandle,
    val protection: ProtectionViewModel,
    val entry: (Long?) -> Unit,
    val search: (ExpenseFilter) -> Unit
)

@Composable
internal fun LedgerScreen(
    model: LedgerViewModel,
    feed: MonthFeed,
    today: LocalDate,
    actions: MainActions,
    settingsContent: @Composable () -> Unit
) {
    var page by rememberSaveable { mutableIntStateOf(R.string.ledger) }
    val holder = rememberSaveableStateHolder()
    BackHandler(page != R.string.ledger) { page = R.string.ledger }
    val snackbar = remember { SnackbarHostState() }
    val notice by model.notice.collectAsStateWithLifecycle()
    notice?.let { month ->
        val label = stringResource(R.string.month_label, month.year, month.monthValue)
        val message = stringResource(R.string.saved_month, label)
        val action = stringResource(R.string.view_month)
        LaunchedEffect(month) {
            if (snackbar.showSnackbar(message, action) ==
                SnackbarResult.ActionPerformed
            ) {
                page = R.string.ledger
                model.select(month)
            }
            model.notice.value = null
        }
    }
    Scaffold(
        topBar = {
            if (page != R.string.settings) {
                MonthBar(feed.month, YearMonth.from(today), model::select)
            }
        },
        bottomBar = { LedgerBottomBar(page, { page = it }, actions) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            holder.SaveableStateProvider(page) {
                if (page == R.string.settings) {
                    settingsContent()
                } else {
                    MonthContent(model, feed.month) {
                        if (page == R.string.chart) {
                            ChartScreen(actions.handle, feed.month, today, actions.search)
                        } else {
                            key(feed.month.toString()) {
                                LedgerList(feed, today, actions.entry, {
                                    CopyWarning(actions.protection)
                                }) { model.select(feed.month) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthContent(
    model: LedgerViewModel,
    month: YearMonth,
    content: @Composable () -> Unit
) {
    Box(
        Modifier.fillMaxSize().pointerInput(month) {
            var distance = 0f
            val threshold = 72.dp.toPx()
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragEnd = {
                    if (distance > threshold) model.select(month.minusMonths(1))
                    if (distance < -threshold) model.select(month.plusMonths(1))
                }
            ) { _, delta -> distance += delta }
        }
    ) {
        content()
    }
}

@Composable
internal fun LedgerList(
    feed: MonthFeed,
    today: LocalDate,
    edit: (Long) -> Unit,
    warning: @Composable () -> Unit,
    retry: () -> Unit
) {
    val listState = rememberLazyListState()
    val pages = key(feed) { feed.pages.collectAsLazyPagingItems() }
    val summary by feed.monthly.collectAsStateWithLifecycle()
    val days by feed.daily.collectAsStateWithLifecycle()
    val grouped = rememberGroupedRows(pages)
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = width - 40.dp < 300.dp || density.fontScale > 1.2f
    val refresh = pages.loadState.refresh
    val append = pages.loadState.append
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        val (rows, groups) = grouped.value
        item(key = "summary", contentType = "summary") {
            Summary(summary, retry)
            warning()
        }
        if (refresh is LoadState.Error) {
            item { Retry(R.string.read_error, pages::retry) }
        } else if (rows.isEmpty()) {
            item { EmptyMonth(refresh, feed.month != YearMonth.from(today)) }
        }
        // 仅用已加载的行划分吸顶组头，金额来自独立的全日查询。
        groups.forEach { range ->
            val date = rows[range.first].date
            stickyHeader(key = date.toString(), contentType = "day") {
                DayHeader(date, today, days, retry)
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

internal data class GroupedRows(val rows: List<Transaction>, val groups: List<IntRange>)

@Composable
internal fun rememberGroupedRows(pages: LazyPagingItems<Transaction>): State<GroupedRows> =
    remember(pages) {
        derivedStateOf {
            val snapshot = pages.itemSnapshotList.items
            GroupedRows(snapshot, dayRanges(snapshot.size) { snapshot[it].date })
        }
    }

// DAO 按日期倒序，整份快照中同日连续。二分找下一天，不按分页边界分组。
internal fun dayRanges(size: Int, dateAt: (Int) -> LocalDate): List<IntRange> = buildList {
    var start = 0
    while (start < size) {
        val date = dateAt(start)
        var low = start + 1
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (dateAt(mid) == date) low = mid + 1 else high = mid
        }
        add(start until low)
        start = low
    }
}

@Composable
private fun EmptyMonth(refresh: LoadState, historical: Boolean) {
    if (refresh is LoadState.Loading) {
        Loading()
    } else {
        Column(
            Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(stringResource(R.string.empty_month), fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(if (historical) R.string.history_tip else R.string.add_tip),
                Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MonthBar(month: YearMonth, current: YearMonth, select: (YearMonth) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(
            headerColor
        ).statusBarsPadding().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = { show = true }) {
            Text(
                stringResource(R.string.month_button, month.year, month.monthValue),
                fontSize = 19.sp,
                color = headerInk,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (month != current) {
            TextButton(onClick = { select(current) }) {
                Text(stringResource(R.string.back_month), color = headerInk)
            }
        }
    }
    if (show) {
        MonthPicker(month, current, onDismiss = { show = false }) {
            show = false
            select(it)
        }
    }
}

@Composable
private fun LedgerBottomBar(page: Int, switch: (Int) -> Unit, actions: MainActions) {
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val labels =
            listOf(
                R.string.ledger,
                R.string.chart,
                R.string.add_entry,
                R.string.search,
                R.string.settings
            )
        val icons = listOf(
            R.drawable.ic_action_ledger,
            R.drawable.ic_action_chart,
            R.drawable.ic_action_plus,
            R.drawable.ic_action_search,
            R.drawable.ic_action_settings
        )
        labels.forEachIndexed { index, id ->
            val title = stringResource(id)
            val color = MaterialTheme.colorScheme
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val painter = painterResource(icons[index])
                if (id == R.string.add_entry) {
                    IconButton(
                        onClick = { actions.entry(null) },
                        modifier = Modifier.size(
                            60.dp,
                            52.dp
                        ).background(color.primary, RoundedCornerShape(16.dp))
                    ) {
                        Icon(painter, title, Modifier.size(32.dp), tint = color.onPrimary)
                    }
                } else {
                    val active = id == page
                    val ink = if (active) color.onSurface else color.onSurfaceVariant
                    Column(
                        Modifier.clickable {
                            if (id ==
                                R.string.search
                            ) {
                                actions.search(ExpenseFilter())
                            } else {
                                switch(id)
                            }
                        }.semantics(mergeDescendants = true) { selected = active },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(painter, null, tint = ink)
                        Text(title, fontSize = 12.sp, color = ink)
                    }
                }
            }
        }
    }
}
