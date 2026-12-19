package com.asterfall.accountbook.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.LocalDate

@Composable
internal fun CategoryIcon(category: Category) = CategoryIcon(category.iconKey, category.type)

@Composable
internal fun CategoryIcon(key: String, type: TransactionType) {
    val colors = LocalAccountBookColors.current
    val background = if (type == TransactionType.INCOME) {
        colors.incomeBackground
    } else {
        colors.expenseBackground
    }
    Box(
        Modifier.size(40.dp).background(background, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painterResource(CategoryIconCatalog.drawable(key) ?: R.drawable.ic_book_star),
            tint = colors.categoryInk,
            contentDescription = null,
            modifier = Modifier.size(26.dp)
        )
    }
}

@Composable
internal fun dateLabel(date: LocalDate, today: LocalDate) = when {
    date == today -> stringResource(R.string.today)
    date.year == today.year -> stringResource(R.string.day_label, date.monthValue, date.dayOfMonth)
    else -> stringResource(R.string.date_full, date.year, date.monthValue, date.dayOfMonth)
}
