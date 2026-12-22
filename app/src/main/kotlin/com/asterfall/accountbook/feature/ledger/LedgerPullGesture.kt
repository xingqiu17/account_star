package com.asterfall.accountbook.feature.ledger

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import java.time.YearMonth
import kotlin.math.abs

@Composable
internal fun Modifier.pullMonth(
    month: YearMonth,
    current: YearMonth,
    list: LazyListState,
    pages: LazyPagingItems<*>,
    select: (YearMonth) -> Unit
): Modifier {
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    val onSelect by rememberUpdatedState(select)
    val gesture = remember(month, current, list, pages, threshold) {
        MonthGesture(MonthTouch(LedgerPullSwitch(month, current, threshold)), { onSelect(it) }) {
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
    val raw = gesture.raw
    val offset by animateFloatAsState(
        targetValue = threshold / 2 * raw / (threshold + abs(raw)),
        animationSpec = if (raw == 0f) spring() else snap(),
        label = "monthPull"
    )
    return clipToBounds().trackTouch(gesture, month).nestedScroll(gesture)
        .graphicsLayer { translationY = offset }
}

private fun Modifier.trackTouch(gesture: MonthGesture, month: YearMonth): Modifier =
    pointerInput(gesture) {
        val thresholdX = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (down.type != PointerType.Touch || currentEvent.changes.size != 1) {
                return@awaitEachGesture
            }
            val slop = viewConfiguration.touchSlop
            gesture.touch.begin()
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                    if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                    val delta = change.position - down.position
                    val horizontal = gesture.touch.move(delta.x, delta.y, slop)
                    if (horizontal) change.consume()
                    if (!change.pressed) {
                        val direction = if (horizontal) {
                            horizontalSwipeDirection(delta.x, delta.y, thresholdX)
                        } else {
                            0
                        }
                        gesture.release(month, direction)
                    }
                } while (change.pressed)
            } finally {
                gesture.cancel()
            }
        }
    }

private class MonthGesture(
    val touch: MonthTouch,
    private val select: (YearMonth) -> Unit,
    private val edges: () -> PullEdges
) : NestedScrollConnection {
    var raw by mutableFloatStateOf(0f)
        private set

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || !touch.vertical) return Offset.Zero
        val consumed = touch.retract(available.y)
        raw = touch.distance
        return Offset(0f, consumed)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        if (source != NestedScrollSource.UserInput || !touch.vertical || available.y == 0f) {
            return Offset.Zero
        }
        val taken = touch.drag(available.y, edges(), SystemClock.elapsedRealtime())
        raw = touch.distance
        return Offset(0f, taken)
    }

    fun release(month: YearMonth, direction: Int) {
        if (direction != 0) {
            select(month.plusMonths(direction.toLong()))
        } else if (touch.vertical) {
            touch.end(edges(), SystemClock.elapsedRealtime())?.let(select)
        }
    }

    fun cancel() {
        touch.cancel()
        raw = 0f
    }

    override suspend fun onPreFling(available: Velocity): Velocity =
        if (touch.consumeFling()) Velocity(0f, available.y) else Velocity.Zero
}
