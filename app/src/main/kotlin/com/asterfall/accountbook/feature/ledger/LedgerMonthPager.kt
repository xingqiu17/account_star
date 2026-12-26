package com.asterfall.accountbook.feature.ledger

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.feature.backup.CopyWarning
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val FIRST_LEDGER_MONTH = YearMonth.from(LedgerCalendar.FIRST_DATE)

internal fun monthAtPage(page: Int): YearMonth = FIRST_LEDGER_MONTH.plusMonths(page.toLong())

internal fun pageOfMonth(month: YearMonth): Int =
    ChronoUnit.MONTHS.between(FIRST_LEDGER_MONTH, month).toInt()

internal fun ledgerMonthCount(current: YearMonth): Int = pageOfMonth(current) + 1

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
    val target get() = transition?.toMonth ?: monthAtPage(state.targetPage)
    val busy get() = state.isScrollInProgress || transition != null

    fun resetToken(month: YearMonth): Int = resets[month] ?: 0

    // 预热时 feed 可能临时指向远月，只有确认切月才使原页的滚动位置失效。
    fun confirm(month: YearMonth) {
        if (month == confirmed) return
        resets[confirmed] = resetToken(confirmed) + 1
        confirmed = month
        select(month)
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
    val feeds by model.feeds.collectAsStateWithLifecycle()
    val state = pager.state
    LaunchedEffect(state) {
        model.feed.value?.let { state.scrollToPage(pageOfMonth(it.month)) }
        launch {
            snapshotFlow { state.targetPage }.collect { model.preload(monthAtPage(it)) }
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
        beyondViewportPageCount = 1,
        key = { monthAtPage(it).toString() }
    ) { page ->
        val feed = feeds[monthAtPage(page)] ?: return@HorizontalPager
        Box(Modifier.fillMaxSize()) {
            LedgerList(
                feed,
                today,
                LedgerRowActions(actions.entry, { model.remove(actions.handle, it) }, pager),
                warning = { CopyWarning(actions.protection) },
                retry = { model.retry(feed.month) }
            )
        }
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
