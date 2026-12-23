package com.asterfall.accountbook.feature.entry

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val COMPACT_ENTRY_HEIGHT_DP = 280f

internal fun isCompactEntryViewport(availableHeightDp: Float, panelOpen: Boolean): Boolean =
    panelOpen && availableHeightDp < COMPACT_ENTRY_HEIGHT_DP

@Composable
internal fun EntryLayout(
    state: EntryUiState,
    collapse: () -> Unit,
    header: @Composable () -> Unit,
    grid: @Composable () -> Unit,
    panel: @Composable () -> Unit
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .statusBarsPadding().navigationBarsPadding().imePadding()
    ) {
        val panelOpen = state.panelOpen
        val compact = isCompactEntryViewport(maxHeight.value, panelOpen)
        val page = if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(Modifier.fillMaxSize().then(page)) {
            header()
            BoxWithConstraints(if (compact) Modifier else Modifier.weight(1f)) {
                val row = 60.dp + with(LocalDensity.current) { 18.sp.toDp() }
                val limit = if (compact) {
                    Modifier
                } else {
                    Modifier.heightIn(max = maxHeight - minOf(row, maxHeight * 0.45f))
                }
                Column(Modifier.fillMaxWidth()) {
                    // 整页滚动时网格仍须有界，输入面板不再单独滚动。
                    Box(if (compact) Modifier.height(row) else Modifier.weight(1f)) { grid() }
                    AnimatedVisibility(
                        visible = panelOpen,
                        modifier = limit,
                        enter = expandVertically(expandFrom = Alignment.Top),
                        exit = shrinkVertically(shrinkTowards = Alignment.Top)
                    ) {
                        EntryPanelSurface(compact, panelOpen && !state.locked, collapse, panel)
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryPanelSurface(
    compact: Boolean,
    enabled: Boolean,
    collapse: () -> Unit,
    panel: @Composable () -> Unit
) {
    val scroll = rememberScrollState()
    val drag = rememberPanelDrag(enabled, scroll, collapse)
    val active = drag.takeIf { enabled && !it.closing }
    Box(Modifier.trackPanelTouch(active, compact)) {
        Surface(
            modifier = Modifier.panelOffset(drag),
            color = LocalAccountBookColors.current.card,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            val content = if (compact) Modifier else Modifier.verticalScroll(scroll)
            Column(content) {
                PanelHandle(active, collapse)
                panel()
            }
        }
    }
}

@Composable
internal fun EntryCategories(
    state: EntryUiState,
    select: (Long) -> Unit,
    manage: (TransactionType) -> Unit
) {
    val type = state.draft.type
    val selectedId = state.draft.categoryId
    val enabled = remember(state.categories, type) { state.categories?.filter { it.type == type } }
    val categories = remember(enabled, selectedId, state.original) { state.gridOptions(enabled) }
    key(type) {
        CategoryGrid(Modifier.fillMaxSize()) {
            if (categories == null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.loading))
                }
                return@CategoryGrid
            }
            items(categories, key = { it.id }) { category ->
                CategoryGridTile(category, category.id == selectedId) { select(category.id) }
            }
            val first = categories.firstOrNull()
            if (first != null && !first.isEnabled) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val hint = if (SystemCategories.isSystemHidden(first)) {
                        R.string.original_undefined
                    } else {
                        R.string.original_disabled
                    }
                    Text(stringResource(hint))
                }
            }
            if (enabled?.isEmpty() == true) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text(stringResource(R.string.no_categories))
                        Button(onClick = { manage(type) }, enabled = !state.locked) {
                            Text(stringResource(R.string.manage_categories))
                        }
                    }
                }
            }
        }
    }
}

internal fun EntryUiState.gridOptions(enabled: List<Category>?): List<Category>? {
    val previous = original?.category?.takeIf { it.id == draft.categoryId }
    return if (enabled != null && previous != null && enabled.none { it.id == previous.id }) {
        listOf(previous.copy(isEnabled = false)) + enabled
    } else {
        enabled
    }
}

@Composable
internal fun Suggestions(state: EntryUiState, apply: (String) -> Unit) {
    if (state.names.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.names) { suggestion ->
            Surface(
                onClick = { apply(suggestion) },
                enabled = !state.locked,
                color = LocalAccountBookColors.current.mutedSurface,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(suggestion, Modifier.padding(12.dp, 6.dp), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun AmountKeyboard(locked: Boolean, press: (String) -> Unit) {
    val point = stringResource(R.string.symbol_dot)
    val density = LocalDensity.current
    val size = LocalWindowInfo.current.containerSize
    val compact = size.height / density.density < 700 || density.fontScale > 1.4f
    val width = size.width / density.density
    val columns = if (compact && width >= 317) 6 else 3
    val gap = if (compact && width < 342) 1.dp else 6.dp
    val keys = remember(point, columns) {
        ((1..9).map { it.toString() } + listOf(point, "0", "")).chunked(columns)
    }
    val shape = RoundedCornerShape(12.dp)
    val border = BorderStroke(1.dp, LocalAccountBookColors.current.divider)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        keys.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                line.forEach { digit ->
                    Surface(
                        onClick = { press(digit) },
                        enabled = !locked,
                        shape = shape,
                        modifier = Modifier.weight(1f).height(42.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = border
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (digit.isEmpty()) {
                                Icon(
                                    painterResource(R.drawable.ic_action_erase),
                                    stringResource(R.string.backspace)
                                )
                            } else {
                                Text(
                                    digit,
                                    style = MaterialTheme.typography.titleLarge.tabularNumbers(),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun clampWheelDate(year: Int, month: Int, day: Int, today: LocalDate): LocalDate {
    val target = YearMonth.of(year, month)
    return target.atDay(day.coerceIn(1, target.lengthOfMonth()))
        .coerceIn(LedgerCalendar.FIRST_DATE, today)
}

@Composable
internal fun DateWheel(
    date: LocalDate,
    today: LocalDate,
    dismiss: () -> Unit,
    apply: (LocalDate) -> Unit
) {
    var value by rememberSaveable {
        mutableStateOf(date.coerceIn(LedgerCalendar.FIRST_DATE, today))
    }
    val year = rememberLazyListState(value.year - LedgerCalendar.FIRST_DATE.year)
    val month = rememberLazyListState(value.monthValue - 1)
    val day = rememberLazyListState(value.dayOfMonth - 1)
    val moving = year.isScrollInProgress || month.isScrollInProgress || day.isScrollInProgress
    fun move(y: Int = value.year, m: Int = value.monthValue, d: Int = value.dayOfMonth) {
        value = clampWheelDate(y, m, d, today)
    }
    AccountBookBottomSheet(dismiss) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = dismiss, contentPadding = PaddingValues(horizontal = 24.dp)) {
                Text(stringResource(R.string.cancel), color = MaterialTheme.colorScheme.onSurface)
            }
            Text(
                stringResource(R.string.choose_date),
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold
            )
            Button(onClick = { apply(value) }, enabled = !moving) {
                Text(stringResource(R.string.confirm))
            }
        }
        val lastMonth = if (value.year == today.year) today.monthValue else 12
        val lastDay = if (YearMonth.from(value) == YearMonth.from(today)) {
            today.dayOfMonth
        } else {
            value.lengthOfMonth()
        }
        Box(
            Modifier.weight(1f, fill = false).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.fillMaxWidth().height(44.dp)
                    .background(LocalAccountBookColors.current.highlight, RoundedCornerShape(12.dp))
            )
            Row {
                val years = LedgerCalendar.FIRST_DATE.year..today.year
                val cell = Modifier.weight(1f)
                year.Wheel(Modifier.weight(1.3f), years, value.year, R.string.year) { move(y = it) }
                month.Wheel(cell, 1..lastMonth, value.monthValue, R.string.month_short) {
                    move(m = it)
                }
                day.Wheel(cell, 1..lastDay, value.dayOfMonth, R.string.day) { move(d = it) }
            }
        }
        TextButton(onClick = { value = today }, Modifier.fillMaxWidth(), enabled = !moving) {
            Text(stringResource(R.string.reset_today), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun LazyListState.Wheel(
    modifier: Modifier,
    range: IntRange,
    value: Int,
    label: Int,
    select: (Int) -> Unit
) {
    val state = this
    val scope = rememberCoroutineScope()
    val latestSelect by rememberUpdatedState(select)
    // 上下对称留白，居中项的布局偏移正好为零。
    val center by remember(state) {
        derivedStateOf {
            state.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset) }?.index
                ?: state.firstVisibleItemIndex
        }
    }
    LaunchedEffect(state, range, value) {
        val target = value - range.first
        if (state.firstVisibleItemIndex != target || state.firstVisibleItemScrollOffset != 0) {
            launch { state.animateScrollToItem(target) }.join()
        }
        snapshotFlow { if (state.isScrollInProgress) null else center }
            .collect { index ->
                if (index != null && index != target) latestSelect(range.first + index)
            }
    }
    BoxWithConstraints(modifier.height(220.dp)) {
        val inset = (maxHeight - 44.dp).coerceAtLeast(0.dp) / 2
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(vertical = inset),
            flingBehavior = rememberSnapFlingBehavior(state)
        ) {
            items(range.count()) { index ->
                val active = index == center
                val colors = MaterialTheme.colorScheme
                val muted = colors.onSurfaceVariant.copy(alpha = 0.7f)
                Box(
                    Modifier.fillMaxWidth().height(44.dp).clickable {
                        scope.launch { state.animateScrollToItem(index) }
                    }.semantics { selected = active },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(label, range.first + index),
                        style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                        fontSize = if (active) 17.sp else 15.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) colors.onSurface else muted
                    )
                }
            }
        }
    }
}
