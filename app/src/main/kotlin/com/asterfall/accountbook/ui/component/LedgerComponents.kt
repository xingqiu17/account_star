package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.LocalDate

@Composable
internal fun CategoryIcon(
    category: Category,
    containerSize: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    disabled: Boolean = false
) {
    CategoryBadge(category.type, containerSize, disabled) { tint ->
        CategoryGlyph(category.iconKey, category.iconDisplayMode, iconSize, tint)
    }
}

@Composable
internal fun CategoryIcon(
    key: String,
    type: TransactionType,
    mode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME,
    large: Boolean = false
) {
    CategoryBadge(type, if (large) 64.dp else 40.dp) { tint ->
        CategoryGlyph(key, mode, if (large) 40.dp else 22.dp, tint)
    }
}

@Composable
internal fun CategoryBadge(
    type: TransactionType,
    containerSize: Dp = 40.dp,
    disabled: Boolean = false,
    content: @Composable (Color) -> Unit
) {
    val warm = LocalAccountBookColors.current
    val income = type == TransactionType.INCOME
    val background = when {
        disabled -> warm.mutedSurface
        income -> warm.incomeBackground
        else -> warm.expenseBackground
    }
    Box(
        Modifier.size(containerSize).background(background, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        content(if (income) warm.income else warm.categoryInk)
    }
}

@Composable
private fun CategoryGlyph(key: String, mode: IconDisplayMode, iconSize: Dp, tint: Color) {
    if (key.startsWith(CategoryIconKeys.CUSTOM_PREFIX)) {
        CustomIcon(key, mode, Modifier.size(iconSize), tint)
    } else {
        Icon(
            painterResource(CategoryIconCatalog.drawable(key) ?: R.drawable.ic_book_star),
            tint = tint,
            contentDescription = null,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
internal fun dateLabel(date: LocalDate, today: LocalDate) = when {
    date == today -> stringResource(R.string.today)
    date.year == today.year -> stringResource(R.string.day_label, date.monthValue, date.dayOfMonth)
    else -> stringResource(R.string.date_full, date.year, date.monthValue, date.dayOfMonth)
}
