package com.asterfall.accountbook.feature.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.feature.backup.ProtectionViewModel
import com.asterfall.accountbook.feature.chart.ChangeViewModel
import com.asterfall.accountbook.feature.chart.ChartPeriod
import com.asterfall.accountbook.feature.chart.ChartScreen
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
    val current = YearMonth.from(today)
    val changes: ChangeViewModel = hiltViewModel()
    val pager = if (page == R.string.ledger) {
        rememberLedgerPager(model, feed.month, current)
    } else {
        null
    }
    val jump by rememberUpdatedState<(YearMonth) -> Unit> { month ->
        if (pager == null) model.select(month) else pager.jump(month)
    }
    val requestMonth = rememberMonthRequest(changes, actions.handle, feed.month, today, jump)
    BackHandler(page != R.string.ledger) { page = R.string.ledger }
    val snackbar = remember { SnackbarHostState() }
    DeletionNotice(model)
    SavedMonthNotice(model, snackbar) {
        page = R.string.ledger
        requestMonth(it)
    }
    Scaffold(
        topBar = {
            if (page != R.string.settings) {
                MonthBar(
                    pager?.target ?: feed.month,
                    current,
                    requestMonth,
                    pager != null && changes.adjusted
                ) {
                    pager?.interrupt()
                }
            }
        },
        bottomBar = { LedgerBottomBar(page, { page = it }, actions) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            holder.SaveableStateProvider(page) {
                when {
                    pager != null -> LedgerMonths(pager, model, today, actions)

                    page == R.string.chart -> {
                        val period = ChartPeriod(actions.handle, feed.month, today)
                        ChartScreen(period, actions.search, changes, actions.entry)
                    }

                    else -> settingsContent()
                }
            }
        }
    }
}

@Composable
internal fun LedgerList(
    feed: MonthFeed,
    today: LocalDate,
    actions: LedgerRowActions,
    warning: @Composable () -> Unit,
    retry: () -> Unit
) {
    val current = YearMonth.from(today)
    // 远距离跳页可能直接销毁旧页，重新入窗时不复用其保存的底部位置。
    val listState = key(feed) { rememberLazyListState() }
    val pages = key(feed) { feed.pages.collectAsLazyPagingItems() }
    val gesture = rememberMonthGesture(feed.month, current, listState, pages, actions.pager)
    val anchor = rememberPageAnchor(feed, actions, listState, gesture)
    // 山景跟随月份页存活，滚回列表顶部时复用矢量绘制缓存。
    val landscape = painterResource(R.drawable.ledger_landscape)
    val summary by feed.monthly.collectAsStateWithLifecycle()
    val days by feed.daily.collectAsStateWithLifecycle()
    val grouped = rememberGroupedRows(pages)
    val density = LocalDensity.current
    val width = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = width - 40.dp < 300.dp || density.fontScale > 1.2f
    val refresh = pages.loadState.refresh
    val append = pages.loadState.append
    MonthPullHint(feed.month, gesture)
    IconList(
        Modifier.fillMaxSize().onPlaced { anchor.layout = it }
            .pullMonth(gesture, actions.pager),
        state = listState,
        moving = { actions.pager?.busy == true || gesture.distance != 0f },
        overscrollEffect = null
    ) {
        val (rows, groups) = grouped.value
        item(key = "summary", contentType = "summary") {
            Summary(summary, landscape, retry)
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

@Composable
private fun rememberPageAnchor(
    feed: MonthFeed,
    actions: LedgerRowActions,
    listState: LazyListState,
    gesture: MonthGesture
): DeleteAnchor {
    val pager = actions.pager
    var consumed by remember(listState) { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val anchor = remember(feed, density, actions) {
        with(density) { DeleteAnchor(8.dp.roundToPx(), 12.dp.roundToPx(), pager, actions.remove) }
    }
    LaunchedEffect(pager, feed.month, listState, anchor, gesture) {
        if (pager == null) return@LaunchedEffect
        fun offscreen() = monthAtPage(pager.state.settledPage) != feed.month
        launch {
            snapshotFlow {
                pager.busy || gesture.distance != 0f || offscreen()
            }.distinctUntilChanged().collect { dismiss -> if (dismiss) anchor.dismiss() }
        }
        launch {
            snapshotFlow {
                if (pager.busy) null else offscreen() to pager.resetToken(feed.month)
            }.collectLatest { status ->
                val (offscreen, reset) = status ?: return@collectLatest
                if (!offscreen && reset == consumed) return@collectLatest
                // 立即打断离屏惯性，只有主动拖动抢占归顶时才等待空闲。
                while (!listState.resetToTop()) {
                    snapshotFlow { pager.busy || listState.isScrollInProgress }.first { !it }
                }
                consumed = reset
            }
        }
    }
    return anchor
}

private suspend fun LazyListState.resetToTop(): Boolean =
    resetPagePosition(firstVisibleItemIndex, firstVisibleItemScrollOffset) { scrollToItem(0) }

internal suspend fun resetPagePosition(
    index: Int,
    offset: Int,
    scrollToTop: suspend () -> Unit
): Boolean {
    if (index == 0 && offset == 0) return true
    return try {
        scrollToTop()
        true
    } catch (_: CancellationException) {
        // 用户拖动抢占时保留未消费的重置，页面离场时仍向外传播取消。
        currentCoroutineContext().ensureActive()
        false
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
            // 图标和间距占用原有的 64 dp 垂直留白，避免短屏额外滚动。
            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painterResource(R.drawable.ic_action_ledger),
                null,
                Modifier.padding(bottom = 16.dp).size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
    select: (YearMonth) -> Unit,
    warnOnSwipe: Boolean,
    onOpen: () -> Unit
) {
    var show by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(headerColor).statusBarsPadding()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = {
            onOpen()
            show = true
        }) {
            Text(
                stringResource(R.string.month_label, month.year, month.monthValue),
                style = MaterialTheme.typography.titleMedium.tabularNumbers(),
                fontSize = 19.sp,
                color = headerInk,
                fontWeight = FontWeight.SemiBold
            )
            Icon(painterResource(R.drawable.ic_action_dropdown), null, tint = headerInk)
        }
        if (warnOnSwipe) {
            Text(
                stringResource(R.string.change_swipe_warning),
                Modifier.weight(1f),
                color = headerInk,
                style = MaterialTheme.typography.labelSmall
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
