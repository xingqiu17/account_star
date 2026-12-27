package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
    cornerRadius: Dp = 12.dp,
    iconSize: Dp = 26.dp,
    disabled: Boolean = false
) {
    val background = if (disabled) {
        LocalAccountBookColors.current.mutedSurface
    } else {
        categoryBackground(category.type)
    }
    CategoryGlyph(
        category.iconKey,
        background,
        containerSize,
        cornerRadius,
        iconSize,
        category.iconDisplayMode
    )
}

@Composable
internal fun CategoryIcon(
    key: String,
    type: TransactionType,
    mode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME,
    large: Boolean = false
) {
    if (large) {
        CategoryGlyph(key, categoryBackground(type), 64.dp, 18.dp, 44.dp, mode)
    } else {
        CategoryGlyph(key, categoryBackground(type), 40.dp, 12.dp, 26.dp, mode)
    }
}

@Composable
private fun categoryBackground(type: TransactionType): Color {
    val colors = LocalAccountBookColors.current
    return if (type == TransactionType.INCOME) colors.incomeBackground else colors.expenseBackground
}

@Suppress("LongParameterList")
@Composable
private fun CategoryGlyph(
    key: String,
    background: Color,
    containerSize: Dp,
    cornerRadius: Dp,
    iconSize: Dp,
    mode: IconDisplayMode
) {
    Box(
        Modifier.size(containerSize).background(background, RoundedCornerShape(cornerRadius)),
        contentAlignment = Alignment.Center
    ) {
        if (key.startsWith(CategoryIconKeys.CUSTOM_PREFIX)) {
            CustomIcon(key, mode, Modifier.size(iconSize))
        } else {
            Icon(
                painterResource(CategoryIconCatalog.drawable(key) ?: R.drawable.ic_book_star),
                tint = LocalAccountBookColors.current.categoryInk,
                contentDescription = null,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
internal fun dateLabel(date: LocalDate, today: LocalDate) = when {
    date == today -> stringResource(R.string.today)
    date.year == today.year -> stringResource(R.string.day_label, date.monthValue, date.dayOfMonth)
    else -> stringResource(R.string.date_full, date.year, date.monthValue, date.dayOfMonth)
}
