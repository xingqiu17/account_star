package com.asterfall.accountbook.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.TransactionType

@Composable
internal fun TypeSwitch(
    type: TransactionType,
    enabled: Boolean = true,
    select: (TransactionType) -> Unit
) {
    PillSwitch(R.string.expense, R.string.income, type == TransactionType.INCOME, enabled) {
        select(if (it) TransactionType.INCOME else TransactionType.EXPENSE)
    }
}

@Composable
internal fun PillSwitch(
    first: Int,
    second: Int,
    right: Boolean,
    enabled: Boolean = true,
    select: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.widthIn(max = 224.dp).selectableGroup()) {
        listOf(first, second).forEach { label ->
            val active = right == (label == second)
            val fill by animateColorAsState(if (active) colors.primary else Color.Transparent)
            val ink by animateColorAsState(
                if (active) colors.onPrimary else colors.onSurfaceVariant
            )
            Surface(
                selected = active,
                onClick = { select(label == second) },
                enabled = enabled,
                modifier = Modifier.weight(1f, fill = false),
                shape = CircleShape,
                shadowElevation = if (active) 2.dp else 0.dp,
                color = fill,
                contentColor = ink
            ) {
                Text(
                    stringResource(label),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}
