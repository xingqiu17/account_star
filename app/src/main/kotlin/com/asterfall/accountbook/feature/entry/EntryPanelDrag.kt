package com.asterfall.accountbook.feature.entry

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import kotlin.math.roundToInt

private const val DISMISS_DISTANCE_DP = 56f
private const val DISMISS_SPEED_DP_PER_SECOND = 900f

internal fun panelExitDistance(height: Int, distance: Float): Int =
    (height - distance.roundToInt()).coerceAtLeast(0)

internal fun shouldDismissEntryPanel(distanceDp: Float, velocityDpPerSecond: Float): Boolean =
    distanceDp >= DISMISS_DISTANCE_DP || velocityDpPerSecond >= DISMISS_SPEED_DP_PER_SECOND

@Composable
internal fun rememberPanelDrag(
    enabled: Boolean,
    scroll: ScrollState,
    collapse: () -> Unit
): PanelDrag {
    val density = LocalDensity.current.density
    val dismiss by rememberUpdatedState(collapse)
    val drag = remember(scroll, density) { PanelDrag(scroll, density) { dismiss() } }
    // 退出未完成就重新展开时，组合尚未销毁。
    LaunchedEffect(enabled) {
        if (enabled && drag.closing) drag.reopen()
    }
    return drag
}

@Composable
internal fun PanelHandle(drag: PanelDrag?, compact: Boolean, collapse: () -> Unit) {
    val warm = LocalAccountBookColors.current
    val label = stringResource(R.string.collapse_entry_panel)
    if (compact) HorizontalDivider(thickness = 1.dp, color = warm.divider)
    Box(
        Modifier.fillMaxWidth().height(18.dp)
            .semantics { contentDescription = label }
            .draggable(
                state = rememberDraggableState { drag?.move(it) },
                orientation = Orientation.Vertical,
                enabled = drag != null,
                onDragStopped = { drag?.finish() }
            ).clickable(enabled = drag != null, onClick = collapse),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(36.dp, 4.dp).background(warm.divider, RoundedCornerShape(2.dp)))
    }
}

@Composable
internal fun Modifier.panelOffset(drag: PanelDrag, motionDisabled: Boolean): Modifier {
    val offset by animateFloatAsState(
        targetValue = drag.distance,
        animationSpec = if (motionDisabled || drag.dragging) snap() else spring(),
        label = "entryPanelPull"
    )
    return graphicsLayer { translationY = offset.coerceAtLeast(0f) }
}

internal fun Modifier.trackPanelTouch(drag: PanelDrag?, compact: Boolean): Modifier {
    if (drag == null) return this
    // 短屏内容由整页滚动接管，仅把手可以拖动面板。
    val scroll = if (compact) Modifier else Modifier.nestedScroll(drag)
    return pointerInput(drag) {
        // 仅在不随面板平移的外层采样，避免把图层位移算入手指速度。
        val tracker = VelocityTracker()
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (down.type != PointerType.Touch || currentEvent.changes.size != 1) {
                return@awaitEachGesture
            }
            tracker.resetTracking()
            tracker.addPosition(down.uptimeMillis, down.position)
            drag.begin()
            var released = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                    if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                    tracker.addPosition(change.uptimeMillis, change.position)
                    released = !change.pressed
                } while (!released)
                drag.release(tracker.calculateVelocity().y)
            } finally {
                if (!released) drag.cancel()
            }
        }
    }.then(scroll)
}

internal class PanelDrag(
    val scroll: ScrollState,
    private val density: Float,
    private val collapse: () -> Unit
) : NestedScrollConnection {
    var distance by mutableFloatStateOf(0f)
        private set
    var closing by mutableStateOf(false)
        private set
    var dragging by mutableStateOf(false)
        private set
    private var releaseVelocity = 0f

    fun begin() {
        if (closing) return
        releaseVelocity = 0f
        dragging = true
    }

    fun release(velocity: Float) {
        dragging = false
        releaseVelocity = velocity
    }

    fun move(delta: Float): Float {
        if (!dragging) return 0f
        val before = distance
        distance = (before + delta).coerceAtLeast(0f)
        return distance - before
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
        return Offset(0f, move(available.y))
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        if (source != NestedScrollSource.UserInput || scroll.value != 0 || available.y <= 0f) {
            return Offset.Zero
        }
        return Offset(0f, move(available.y))
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (closing || dragging || distance == 0f) return Velocity.Zero
        finish()
        return Velocity(0f, available.y)
    }

    fun finish() {
        if (closing || dragging || distance == 0f) return
        if (shouldDismissEntryPanel(distance / density, releaseVelocity / density)) {
            closing = true
            collapse()
        } else {
            cancel()
        }
    }

    fun cancel() {
        dragging = false
        if (!closing) distance = 0f
    }

    fun reopen() {
        dragging = false
        closing = false
        distance = 0f
    }
}
