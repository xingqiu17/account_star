package com.asterfall.accountbook.feature.ledger

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

@Composable
internal fun rememberMonthGesture(
    month: YearMonth,
    current: YearMonth,
    list: LazyListState,
    pages: LazyPagingItems<*>,
    pager: LedgerMonthPager?
): MonthGesture {
    val threshold = with(LocalDensity.current) { PULL_THRESHOLD.toPx() }
    return remember(month, current, list, pages, threshold, pager) {
        MonthGesture(LedgerPullSwitch(month, current, threshold), { pager?.busy != false }) {
            val loads = pages.loadState
            PullEdges(
                atTop = !list.canScrollBackward,
                atBottom = !list.canScrollForward,
                refreshReady = loads.refresh is LoadState.NotLoading,
                appendReady = loads.append is LoadState.NotLoading,
                endReached = loads.append.endOfPaginationReached,
                empty = pages.itemCount == 0
            )
        }
    }
}

@Composable
private fun pullLabel(month: YearMonth, down: Boolean): String {
    val target = if (down) month.plusMonths(1) else month.minusMonths(1)
    return if (target.year == month.year) {
        stringResource(R.string.month_short, target.monthValue)
    } else {
        stringResource(R.string.month_label, target.year, target.monthValue)
    }
}

@Composable
internal fun MonthPullHint(month: YearMonth, gesture: MonthGesture) {
    val raw = gesture.distance
    if (raw == 0f) return
    val down = raw > 0f
    val ready = abs(raw) >= with(LocalDensity.current) { PULL_THRESHOLD.toPx() }
    val message = when {
        ready -> R.string.month_pull_release
        down -> R.string.month_pull_down
        else -> R.string.month_pull_up
    }
    val colors = MaterialTheme.colorScheme
    val ink = when {
        down -> headerInk.copy(alpha = if (ready) 1f else 0.72f)
        ready -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val alignment = if (down) Alignment.TopCenter else Alignment.BottomCenter
    val background = if (down) headerColor else colors.background
    Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
        Box(Modifier.fillMaxWidth().height(80.dp).background(background), alignment) {
            Box(Modifier.height(50.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(message, pullLabel(month, down)),
                    color = ink,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (ready) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

internal fun canPushMonth(size: IntSize?, disabled: Boolean): Boolean =
    !disabled && size != null && size.width > 0 && size.height > 0

@Composable
internal fun Modifier.pullMonth(gesture: MonthGesture, pager: LedgerMonthPager?): Modifier {
    if (pager == null) return this
    val disabled = rememberMotionDisabled()
    val layer = rememberGraphicsLayer()
    val density = LocalDensity.current
    val threshold = with(density) { PULL_THRESHOLD.toPx() }
    val maxShift = with(density) { 80.dp.toPx() }
    fun shift(raw: Float) = maxShift * raw / (threshold * 0.6f + abs(raw))
    val rebound = remember(gesture, disabled) { Animatable(0f) }
    LaunchedEffect(gesture, disabled) {
        if (disabled) return@LaunchedEffect
        snapshotFlow { gesture.distance }.collectLatest { raw ->
            when {
                raw != 0f -> rebound.snapTo(shift(raw))
                pager.busy -> rebound.snapTo(0f)
                rebound.value != 0f -> rebound.animateTo(0f, spring(visibilityThreshold = 0.5f))
            }
        }
    }
    val switch = rememberUpdatedState<(YearMonth, Float) -> Unit> { target, distance ->
        val transition = gesture.snapshot?.takeIf { canPushMonth(it.size, disabled) }?.let {
            VerticalTransition(target, shift(distance), it)
        }
        pager.jump(target, transition)
    }
    return clipToBounds().trackTouch(gesture, switch).nestedScroll(gesture).graphicsLayer {
        val raw = gesture.distance
        translationY = when {
            pager.busy -> 0f
            raw != 0f -> shift(raw)
            else -> rebound.value
        }
    }.background(MaterialTheme.colorScheme.background)
        .recordPull(gesture, layer, disabled)
}

// 仅主动过拉时录制，位移在层外；抬手后不再改写离场帧。
private fun Modifier.recordPull(
    gesture: MonthGesture,
    layer: GraphicsLayer,
    disabled: Boolean
): Modifier = drawWithContent {
    if (!disabled && gesture.recording && !size.isEmpty()) {
        layer.record { this@drawWithContent.drawContent() }
        gesture.snapshot = layer
        drawLayer(layer)
    } else {
        drawContent()
    }
}

private fun Modifier.trackTouch(
    gesture: MonthGesture,
    switch: State<(YearMonth, Float) -> Unit>
): Modifier = pointerInput(gesture) {
    try {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (down.type != PointerType.Touch || currentEvent.changes.size != 1) {
                gesture.cancel()
                return@awaitEachGesture
            }
            if (!gesture.begin()) return@awaitEachGesture
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
            } while (gesture.track(down.id, change, switch.value))
        }
    } finally {
        gesture.cancel()
    }
}

internal class MonthGesture(
    private val pull: LedgerPullSwitch,
    private val blocked: () -> Boolean,
    private val edges: () -> PullEdges
) : NestedScrollConnection {
    val distance get() = pull.distance
    var snapshot: GraphicsLayer? = null
    private var active = false
    private var pulled = false
    private var pending: ((YearMonth, Float) -> Unit)? = null
    private var upDeltaY = 0f
    val recording get() = distance != 0f && pending == null

    fun begin(): Boolean {
        cancel()
        active = !blocked()
        return active
    }

    fun track(
        id: PointerId,
        change: PointerInputChange?,
        switch: (YearMonth, Float) -> Unit
    ): Boolean {
        if (change == null || change.id != id || blocked()) {
            cancel()
        } else if (change.pressed) {
            return true
        } else if (change.changedToUp() && pulled) {
            // Initial 中系统取消已被消费；真实抬手只登记，继续接收队列里的拖动。
            upDeltaY = change.position.y - change.previousPosition.y
            pending = switch
        } else {
            cancel()
        }
        return false
    }

    private fun accepts(source: NestedScrollSource): Boolean {
        if (blocked()) cancel()
        return active && source == NestedScrollSource.UserInput
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (accepts(source)) Offset(0f, pull.retract(available.y)) else Offset.Zero

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        if (!accepts(source) || available.y == 0f) return Offset.Zero
        val taken = pull.pull(available.y, edges())
        if (taken != 0f) pulled = true
        return Offset(0f, taken)
    }

    fun cancel() {
        active = false
        pulled = false
        pending = null
        upDeltaY = 0f
        snapshot = null
        pull.reset()
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (blocked()) cancel()
        val switch = pending ?: return Velocity.Zero
        pending = null
        // Scrollable 已排空 DragDelta；UP 自带的位移只允许回退，不能补足阈值。
        pull.retract(upDeltaY)
        val finalDistance = distance
        pull.release(edges())?.let { switch(it, finalDistance) }
        cancel()
        return Velocity(0f, available.y)
    }
}
