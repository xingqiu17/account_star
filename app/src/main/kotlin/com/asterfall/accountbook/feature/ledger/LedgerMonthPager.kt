package com.asterfall.accountbook.feature.ledger

import android.annotation.SuppressLint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.feature.backup.CopyWarning
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal val FIRST_LEDGER_MONTH = YearMonth.from(LedgerCalendar.FIRST_DATE)

internal fun monthAtPage(page: Int): YearMonth = FIRST_LEDGER_MONTH.plusMonths(page.toLong())

internal fun pageOfMonth(month: YearMonth): Int =
    ChronoUnit.MONTHS.between(FIRST_LEDGER_MONTH, month).toInt()

internal fun ledgerMonthCount(current: YearMonth): Int = pageOfMonth(current) + 1

internal class PendingAlignment(private val start: YearMonth, private val target: YearMonth) {
    fun resolve(settled: YearMonth) = target.takeIf { settled == start }
}

internal fun shouldPreloadMonth(target: YearMonth, loaded: Set<YearMonth>): Boolean =
    target !in loaded

// 连甩打断落位时预测目标可能滞后，先补实际进入视口的月份。
internal fun firstMissingMonth(
    visiblePages: List<Int>,
    targetPage: Int,
    loaded: Set<YearMonth>
): YearMonth? {
    val pages = if (targetPage in visiblePages) visiblePages else visiblePages + targetPage
    return pages.firstNotNullOfOrNull { page ->
        monthAtPage(page).takeIf { shouldPreloadMonth(it, loaded) }
    }
}

internal fun PagerState.headerMonth(transitionMonth: YearMonth?): YearMonth =
    transitionMonth ?: monthAtPage(currentPage)

internal class VerticalTransition(
    val toMonth: YearMonth,
    val shift: Float,
    val snapshot: GraphicsLayer
) {
    var aligned by mutableStateOf(false)
    val progress = Animatable(0f)
}

internal class LedgerMonthPager(
    val state: PagerState,
    private val scope: CoroutineScope,
    private val select: (YearMonth) -> Unit
) {
    private var confirmed = monthAtPage(state.currentPage)
    private val resets = mutableStateMapOf<YearMonth, Int>()
    var tapBlocked = false
    var transition by mutableStateOf<VerticalTransition?>(null)
        private set
    val target get() = state.headerMonth(transition?.toMonth)
    val busy get() = state.isScrollInProgress || transition != null

    fun resetToken(month: YearMonth): Int = resets[month] ?: 0

    // 预热时 feed 可能临时指向远月，只有确认切月才使原页的滚动位置失效。
    fun confirm(month: YearMonth) {
        if (month == confirmed) return
        resets[confirmed] = resetToken(confirmed) + 1
        confirmed = month
        select(month)
    }

    suspend fun align(month: YearMonth) {
        val target = if (busy) {
            val pending = PendingAlignment(confirmed, month)
            snapshotFlow { busy }.first { !it }
            pending.resolve(monthAtPage(state.settledPage)) ?: return
        } else {
            month
        }
        val page = pageOfMonth(target)
        if (state.currentPage != page) state.scrollToPage(page)
        confirmed = target
    }

    fun jump(month: YearMonth, vertical: VerticalTransition? = null) {
        transition = vertical
        confirm(month)
        scope.launch {
            state.scrollToPage(pageOfMonth(month))
            vertical?.aligned = true
        }
    }

    fun interrupt() {
        transition = null
    }
}

@Composable
internal fun rememberLedgerPager(
    model: LedgerViewModel,
    selected: YearMonth,
    current: YearMonth
): LedgerMonthPager {
    val count by rememberUpdatedState(ledgerMonthCount(current))
    val scope = rememberCoroutineScope()
    // 重新进入账本时以选中月为准，不恢复图表切月前的旧页码。
    return remember(model) {
        LedgerMonthPager(PagerState(pageOfMonth(selected)) { count }, scope, model::select)
    }
}

@Composable
internal fun LedgerMonths(
    pager: LedgerMonthPager,
    model: LedgerViewModel,
    today: LocalDate,
    actions: MainActions
) {
    val motionDisabled = rememberMotionDisabled()
    val state = pager.state
    // 只在进入或日历跨月时校准，远月预热的临时 feed 不得打断手势。
    LaunchedEffect(state, YearMonth.from(today)) {
        pager.align(model.selected)
    }
    LaunchedEffect(state) {
        launch {
            snapshotFlow {
                state.layoutInfo.visiblePagesInfo.map { it.index } to state.targetPage
            }.collect { (visible, target) ->
                firstMissingMonth(visible, target, model.feeds.value.keys)?.let(model::preload)
            }
        }
        snapshotFlow { if (pager.busy) null else state.settledPage }
            .collect { page -> if (page != null) pager.confirm(monthAtPage(page)) }
    }
    val transition = pager.transition?.takeIf { it.aligned }
    LaunchedEffect(transition) {
        if (transition != null) {
            transition.progress.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 360f))
            pager.interrupt()
        }
    }
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize().verticalPush(pager),
        flingBehavior = PagerDefaults.flingBehavior(
            state = state,
            snapPositionalThreshold = 0.30f,
            snapAnimationSpec = if (motionDisabled) {
                snap()
            } else {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                    visibilityThreshold = 1f
                )
            }
        ),
        beyondViewportPageCount = 1,
        key = { monthAtPage(it).toString() }
    ) { page ->
        MonthPage(monthAtPage(page), pager, model, today, actions)
    }
}

@Composable
private fun MonthPage(
    month: YearMonth,
    pager: LedgerMonthPager,
    model: LedgerViewModel,
    today: LocalDate,
    actions: MainActions
) {
    // value 仅用于首帧复用已预热的月份，后续由下方按月订阅保持同步。
    @SuppressLint("StateFlowValueCalledInComposition")
    val feed by remember(model, month) {
        model.feeds.map { it[month] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = model.feeds.value[month])
    val loaded = feed
    if (loaded == null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Loading()
        }
        return
    }
    val entry by rememberUpdatedState(actions.entry)
    val rows = remember(model, actions.handle, pager) {
        LedgerRowActions({ entry(it) }, { model.remove(actions.handle, it) }, pager)
    }
    val retry = remember(model, month) { { model.retry(month) } }
    val warning = remember<@Composable () -> Unit>(actions.protection) {
        { CopyWarning(actions.protection) }
    }
    Box(Modifier.fillMaxSize().graphicsLayer()) {
        LedgerList(loaded, today, rows, warning, retry)
    }
}

private fun Modifier.verticalPush(pager: LedgerMonthPager): Modifier = clipToBounds()
    .pointerInput(pager) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            if (pager.transition == null) return@awaitEachGesture
            pager.tapBlocked = true
            pager.interrupt()
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally {
                pager.tapBlocked = false
            }
        }
    }.drawWithContent {
        val transition = pager.transition
        if (transition == null) {
            drawContent()
        } else if (!transition.aligned) {
            translate(top = transition.shift) { drawLayer(transition.snapshot) }
        } else {
            // 两层始终共用同一条交界线，从抬手时的阻尼位置继续移动。
            val travel = if (transition.shift < 0f) -size.height else size.height
            val incoming = (transition.shift - travel) * (1f - transition.progress.value)
            translate(top = incoming + travel) { drawLayer(transition.snapshot) }
            translate(top = incoming) { this@drawWithContent.drawContent() }
        }
    }
