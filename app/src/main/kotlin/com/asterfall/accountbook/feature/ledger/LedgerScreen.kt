package com.asterfall.accountbook.feature.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.feature.backup.CopyWarning
import com.asterfall.accountbook.feature.backup.ProtectionViewModel
import com.asterfall.accountbook.feature.chart.ChartScreen
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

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
    DeletionNotice(model)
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
                MonthBar(feed.month, YearMonth.from(today), page == R.string.ledger, model::select)
            }
        },
        bottomBar = { LedgerBottomBar(page, { page = it }, actions) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            holder.SaveableStateProvider(page) {
                if (page == R.string.settings) {
                    settingsContent()
                } else {
                    if (page == R.string.chart) {
                        MonthContent(model, feed.month) {
                            ChartScreen(actions.handle, feed.month, today, actions.search)
                        }
                    } else {
                        key(feed.month.toString()) {
                            LedgerList(
                                feed,
                                today,
                                LedgerRowActions(actions.entry) {
                                    model.remove(actions.handle, it)
                                },
                                warning = { CopyWarning(actions.protection) },
                                select = model::select
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val HORIZONTAL_RATIO = 1.5f

internal fun horizontalSwipeDirection(dx: Float, dy: Float, threshold: Float): Int = when {
    abs(dx) < threshold || abs(dx) <= abs(dy) * HORIZONTAL_RATIO -> 0
    dx < 0 -> 1
    else -> -1
}

@Composable
private fun MonthContent(
    model: LedgerViewModel,
    month: YearMonth,
    content: @Composable () -> Unit
) {
    Box(
        Modifier.fillMaxSize().pointerInput(month) {
            val threshold = 72.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var dx = 0f
                var dy = 0f
                while (true) {
                    val changes = awaitPointerEvent().changes
                    val change = changes.singleOrNull() ?: return@awaitEachGesture
                    if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                    val delta = change.positionChange()
                    dx += delta.x
                    dy += delta.y
                    if (!change.pressed) {
                        val direction = horizontalSwipeDirection(dx, dy, threshold)
                        if (direction != 0) model.select(month.plusMonths(direction.toLong()))
                        break
                    }
                    val slop = viewConfiguration.touchSlop
                    if (dx * dx + dy * dy > slop * slop) {
                        if (horizontalSwipeDirection(dx, dy, 0f) == 0) return@awaitEachGesture
                        change.consume()
                    }
                }
            }
        }
    ) {
        content()
    }
}

@Composable
internal fun LedgerList(
    feed: MonthFeed,
    today: LocalDate,
    actions: LedgerRowActions,
    warning: @Composable () -> Unit,
    select: (YearMonth) -> Unit
) {
    val retry = { select(feed.month) }
    val current = YearMonth.from(today)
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
    val anchor = remember(feed, density) {
        with(density) { DeleteAnchor(8.dp.roundToPx(), 12.dp.roundToPx(), actions.remove) }
    }
    LazyColumn(
        Modifier.fillMaxSize().onGloballyPositioned { anchor.viewport = it.boundsInWindow() }
            .pullMonth(feed.month, current, listState, pages, select),
        state = listState,
        overscrollEffect = null
    ) {
        val (rows, groups) = grouped.value
        item(key = "summary", contentType = "summary") {
            Summary(summary, retry)
            warning()
        }
        if (refresh is LoadState.Error) {
            item { Retry(R.string.read_error, pages::retry) }
        } else if (rows.isEmpty()) {
            item { EmptyMonth(refresh, feed.month != current) }
        }
        // 仅用已加载的行划分吸顶组头，金额来自独立的全日查询。
        groups.forEach { range ->
            val date = rows[range.first].date
            stickyHeader(key = date.toString(), contentType = "day") {
                val dayTotals by remember(date, feed) { derivedStateOf { days.forDate(date) } }
                DayHeader(date, today, dayTotals, retry)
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
                LedgerDetail(rows[position], compact, actions.edit, anchor)
            }
        }
        if (append is LoadState.Error) item { Retry(R.string.more_error, pages::retry) }
        if (append is LoadState.Loading) item { Loading() }
    }
}

private fun Load<Map<LocalDate, LedgerTotals>>.forDate(date: LocalDate): Load<LedgerTotals?> =
    when (this) {
        Load.Failed -> Load.Failed
        Load.Loading -> Load.Loading
        is Load.Data -> Load.Data(value[date])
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
private fun MonthBar(
    month: YearMonth,
    current: YearMonth,
    ledger: Boolean,
    select: (YearMonth) -> Unit
) {
    var show by remember { mutableStateOf(false) }
    val base = Modifier.fillMaxWidth().background(headerColor)
    val background = if (ledger) base.headerLight(topBar = true) else base
    Row(
        background.statusBarsPadding().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = { show = true }) {
            Text(
                stringResource(R.string.month_label, month.year, month.monthValue),
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                fontSize = 19.sp,
                color = headerInk,
                fontWeight = FontWeight.SemiBold
            )
            Icon(painterResource(R.drawable.ic_action_dropdown), null, tint = headerInk)
        }
        if (month != current) {
            TextButton(
                onClick = { select(current) },
                colors = ButtonDefaults.textButtonColors(
                    containerColor = headerInk.copy(alpha = 0.08f)
                )
            ) {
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
    val warm = LocalAccountBookColors.current
    val color = MaterialTheme.colorScheme
    val destinations = remember {
        listOf(
            R.string.ledger to R.drawable.ic_action_ledger,
            R.string.chart to R.drawable.ic_action_chart,
            R.string.add_entry to R.drawable.ic_action_plus,
            R.string.search to R.drawable.ic_action_search,
            R.string.settings to R.drawable.ic_action_settings
        )
    }
    Column(Modifier.background(warm.card).navigationBarsPadding()) {
        HorizontalDivider(thickness = 1.dp, color = warm.divider)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            destinations.forEach { (id, icon) ->
                val title = stringResource(id)
                val painter = painterResource(icon)
                if (id == R.string.add_entry) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val shape = RoundedCornerShape(16.dp)
                        IconButton(
                            onClick = { actions.entry(null) },
                            modifier = Modifier.size(60.dp, 52.dp).background(color.primary, shape)
                        ) {
                            Icon(painter, title, Modifier.size(32.dp), tint = color.onPrimary)
                        }
                    }
                } else {
                    val active = id == page
                    val ink = if (active) color.onSurface else color.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
                            .clickable {
                                if (id == R.string.search) {
                                    actions.search(ExpenseFilter())
                                } else {
                                    switch(id)
                                }
                            }.semantics(mergeDescendants = true) { selected = active },
                        verticalArrangement = Arrangement.Center,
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
