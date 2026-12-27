package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

private const val CELL_WIDTH_DP = 82f
private const val MIN_COLUMNS = 3
private const val MAX_COLUMNS = 5

internal fun categoryGridColumns(availableWidthDp: Float, fontScale: Float): Int =
    (availableWidthDp / (CELL_WIDTH_DP * fontScale.coerceAtLeast(1f))).toInt()
        .coerceIn(MIN_COLUMNS, MAX_COLUMNS)

// 保留原有网格与拖动浮层参数，另传拖动状态供图标延迟补载（含尾部内容槽）。
@Suppress("LongParameterList")
@Composable
internal fun CategoryGrid(
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    gridModifier: Modifier = Modifier,
    moving: () -> Boolean = { false },
    overlay: @Composable () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: LazyGridScope.() -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = categoryGridColumns(maxWidth.value, LocalDensity.current.fontScale)
        val motion = { state.isScrollInProgress || moving() }
        CompositionLocalProvider(LocalIconMotion provides motion) {
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                modifier = gridModifier,
                state = state,
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content
            )
            overlay()
        }
    }
}

@Composable
internal fun CategoryGridTile(
    category: Category,
    active: Boolean? = null,
    name: String = category.name,
    click: () -> Unit
) {
    CategoryChoice(Modifier.alpha(if (category.isEnabled) 1f else 0.52f), active, click) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CategoryIcon(category, 48.dp, 14.dp, 30.dp, disabled = !category.isEnabled)
            Text(
                name,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun CategoryChoice(
    modifier: Modifier,
    active: Boolean?,
    click: () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val warm = LocalAccountBookColors.current
    val shape = RoundedCornerShape(14.dp)
    val selection = if (active == true) {
        Modifier.background(warm.highlight).border(1.dp, colors.primary, shape)
    } else {
        Modifier
    }
    Box(
        modifier.clip(shape).then(selection).clickable(onClick = click)
            .semantics { if (active != null) selected = active },
        contentAlignment = Alignment.Center
    ) {
        content()
        if (active == true) {
            Icon(
                painterResource(R.drawable.ic_action_check),
                null,
                Modifier.align(Alignment.TopEnd).size(18.dp)
                    .background(colors.primary, CircleShape).padding(2.dp),
                tint = colors.onPrimary
            )
        }
    }
}
