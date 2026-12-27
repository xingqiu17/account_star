package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile

private class CategoryDrag(val grid: LazyGridState, val model: CategoryViewModel) {
    var active by mutableStateOf<Category?>(null)
    var finger by mutableStateOf(Offset.Zero)
    var grab = Offset.Zero
    var width = 0

    private fun hit(point: Offset) = grid.layoutInfo.visibleItemsInfo.firstOrNull {
        val local = point - it.offset.toOffset()
        local.x >= 0 && local.x < it.size.width && local.y >= 0 && local.y < it.size.height
    }

    fun begin(type: TransactionType, point: Offset): Boolean {
        val cell = hit(point)
        val id = cell?.key as? Long
        if (cell != null && id != null && model.begin(type, id)) {
            finger = point
            grab = point - cell.offset.toOffset()
            width = cell.size.width
            active = model.preview.value?.first { it.id == id }
        }
        return active != null
    }

    fun move(point: Offset, enabledCount: Int) {
        finger = point
        val cell = hit(point) ?: return
        val slot = cell.index - 1
        if (slot !in 0 until enabledCount) return
        active?.let { model.moveTo(it.id, slot) }
    }

    fun end(commit: Boolean) {
        active = null
        model.finish(commit)
    }
}

// 仅长按命中启用项后才接管事件；普通点击及滚动继续交给网格。
private fun Modifier.dragCategories(
    type: TransactionType,
    drag: CategoryDrag,
    enabledCount: () -> Int
) = pointerInput(drag) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!drag.begin(type, held.position)) return@awaitEachGesture
        var dropped = false
        try {
            while (!dropped) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                if (change == null || change.id != held.id || change.isConsumed) break
                change.consume()
                if (change.pressed) {
                    drag.move(change.position, enabledCount())
                } else {
                    dropped = true
                }
            }
        } finally {
            drag.end(dropped)
        }
    }
}

@Composable
private fun DragOverlay(drag: CategoryDrag, item: Category, count: Int) {
    val density = LocalDensity.current
    val edge = with(density) { 56.dp.toPx() }
    val speed = with(density) { 8.dp.toPx() }
    LaunchedEffect(drag, item) {
        while (true) {
            withFrameNanos { }
            val info = drag.grid.layoutInfo
            val y = drag.finger.y
            val bottom = info.viewportEndOffset - edge
            val last = info.visibleItemsInfo.find { it.index == count }
            val distance = when {
                y < edge -> y - edge
                last != null && last.offset.y + last.size.height <= info.viewportEndOffset -> 0f
                y > bottom -> y - bottom
                else -> 0f
            }
            val delta = (distance / edge).coerceIn(-1f, 1f) * speed
            if (delta != 0f && drag.grid.scrollBy(delta) != 0f) drag.move(drag.finger, count)
        }
    }
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.zIndex(1f).offset { (drag.finger - drag.grab).round() }
            .width(with(density) { drag.width.toDp() }).scale(1.07f)
            .shadow(6.dp, shape).background(MaterialTheme.colorScheme.surface, shape)
            .clearAndSetSemantics { }
    ) { CategoryGridTile(item) {} }
}

@Composable
internal fun ColumnScope.SortableCategories(
    type: TransactionType,
    enabled: List<Category>,
    disabled: List<Category>,
    model: CategoryViewModel,
    motionDisabled: Boolean
) {
    val grid = rememberLazyGridState()
    val drag = remember(grid, model) { CategoryDrag(grid, model) }
    LaunchedEffect(drag) {
        model.preview.collect { if (it == null) drag.active = null }
    }
    val enabledCount by rememberUpdatedState(enabled.size)
    CategoryGrid(
        modifier = Modifier.weight(1f).fillMaxSize(),
        state = grid,
        moving = { drag.active != null },
        gridModifier = Modifier.dragCategories(type, drag) { enabledCount },
        overlay = { drag.active?.let { DragOverlay(drag, it, enabled.size) } }
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
            SectionTitle(R.string.enabled_categories)
        }
        items(enabled, key = { it.id }, contentType = { "enabled" }) { item ->
            val dragging = drag.active?.id == item.id
            if (motionDisabled && !dragging) {
                CategoryGridTile(item) { model.edit(type, item) }
            } else {
                val tile = if (dragging) {
                    Modifier.alpha(0f)
                } else {
                    Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                }
                Box(tile) { CategoryGridTile(item) { model.edit(type, item) } }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
            SectionTitle(R.string.disabled_categories)
        }
        items(disabled, key = { it.id }, contentType = { "disabled" }) { item ->
            CategoryGridTile(item) { model.edit(type, item) }
        }
    }
}
