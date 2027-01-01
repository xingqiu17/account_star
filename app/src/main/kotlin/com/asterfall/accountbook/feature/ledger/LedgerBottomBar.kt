package com.asterfall.accountbook.feature.ledger

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.ui.component.rememberMotionDisabled
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

@Composable
internal fun LedgerBottomBar(page: Int, switch: (Int) -> Unit, actions: MainActions) {
    val warm = LocalAccountBookColors.current
    val motionDisabled = rememberMotionDisabled()
    Column(Modifier.background(warm.sheet).navigationBarsPadding()) {
        HorizontalDivider(thickness = 1.dp, color = warm.divider)
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LedgerTab(R.string.ledger, R.drawable.ic_action_ledger, page, motionDisabled, switch)
            LedgerTab(R.string.chart, R.drawable.ic_action_chart, page, motionDisabled, switch)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                AddButton { actions.entry(null) }
            }
            LedgerTab(R.string.search, R.drawable.ic_action_search, page, motionDisabled) {
                actions.search(ExpenseFilter())
            }
            LedgerTab(
                R.string.settings,
                R.drawable.ic_action_settings,
                page,
                motionDisabled,
                switch
            )
        }
    }
}

@Composable
private fun AddButton(onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val title = stringResource(R.string.add_entry)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = color.primary,
        modifier = Modifier.size(60.dp, 52.dp).semantics {
            role = Role.Button
            contentDescription = title
        }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_action_plus),
                null,
                Modifier.size(30.dp),
                tint = color.onPrimary
            )
        }
    }
}

private const val ACTIVE_DARKEN = 0.1f

internal fun capsuleColor(active: Boolean, interacting: Boolean, highlight: Color): Color = when {
    active && interacting -> lerp(highlight, Color.Black, ACTIVE_DARKEN)
    active -> highlight
    interacting -> highlight.copy(alpha = 0.65f)
    else -> Color.Transparent
}

@Composable
private fun RowScope.LedgerTab(
    id: Int,
    icon: Int,
    page: Int,
    motionDisabled: Boolean,
    switch: (Int) -> Unit
) {
    val active = id == page
    val color = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val interacting = pressed || focused
    // 动画值只在绘制时读取，按压和焦点反馈沿用原有胶囊的过渡。
    val marker by tabColor(if (active) color.primary else Color.Transparent, motionDisabled)
    val target = if (interacting) {
        capsuleColor(active, interacting, color.secondaryContainer)
    } else {
        Color.Transparent
    }
    val feedback by tabColor(target, motionDisabled)
    Column(
        Modifier.weight(1f).heightIn(min = 48.dp)
            .drawBehind {
                if (marker.alpha > 0f) {
                    val width = 21.dp.toPx()
                    drawRoundRect(
                        marker,
                        topLeft = Offset((size.width - width) / 2, -6.dp.toPx()),
                        size = Size(width, 3.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx())
                    )
                }
            }
            .clickable(source, indication = null) { switch(id) }
            .semantics(mergeDescendants = true) { selected = active },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth(0.78f).wrapContentWidth().widthIn(max = 56.dp)
                .fillMaxWidth().height(32.dp).clip(CircleShape)
                .drawBehind { if (feedback.alpha > 0f) drawRect(feedback) },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painterResource(icon),
                null,
                modifier = Modifier.size(23.dp),
                tint = if (active) color.onSurface else color.onSurfaceVariant
            )
        }
        Text(
            stringResource(id),
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) color.onSurface else color.onSurfaceVariant
        )
    }
}

@Composable
private fun tabColor(target: Color, motionDisabled: Boolean) = if (motionDisabled) {
    rememberUpdatedState(target)
} else {
    animateColorAsState(target, tween(120), label = "ledgerTab")
}
