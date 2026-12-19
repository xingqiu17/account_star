package com.asterfall.accountbook.feature.entry

import android.widget.NumberPicker
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.ui.component.CategoryIcon
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun CategoryGrid(
    state: EntryUiState,
    expanded: Boolean,
    toggle: () -> Unit,
    select: (Long) -> Unit
) {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val scale = density.fontScale
    val available = size.width / density.density - 32
    val columns = (available / (62 * scale.coerceAtLeast(1f))).toInt().coerceIn(3, 5)
    val categories = state.categories?.filter { it.type == state.draft.type }
    val lines = when {
        state.draft.type == TransactionType.INCOME -> 1
        expanded -> 6
        size.height / density.density < 740 -> 2
        else -> 3
    }
    val rowHeight = (50 + 23 * scale).dp
    when {
        categories == null -> Text(stringResource(R.string.loading))

        categories.isEmpty() -> Text(
            stringResource(R.string.no_categories),
            color = MaterialTheme.colorScheme.error
        )

        else -> key(state.draft.type) {
            LazyVerticalGrid(
                GridCells.Fixed(columns),
                Modifier.fillMaxWidth().height(rowHeight * lines)
            ) {
                items(categories, key = { it.id }) { category ->
                    CategoryCell(
                        category,
                        category.id == state.draft.categoryId,
                        Modifier.heightIn(min = rowHeight).clickable(enabled = !state.locked) {
                            select(category.id)
                        }
                    )
                }
            }
        }
    }
    if (state.draft.type == TransactionType.EXPENSE) {
        TextButton(onClick = toggle, modifier = Modifier.fillMaxWidth(), enabled = !state.locked) {
            Text(
                stringResource(if (expanded) R.string.collapse else R.string.expand),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CategoryCell(category: Category, checked: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val fill = if (checked) colors.primary.copy(alpha = 0.3f) else Color.Transparent
    Box(modifier.background(fill, RoundedCornerShape(14.dp)).semantics { selected = checked }) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CategoryIcon(category)
            Text(category.name, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (checked) {
            Text(
                stringResource(R.string.selected_symbol),
                Modifier.align(Alignment.TopEnd),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
internal fun Suggestions(state: EntryUiState, apply: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.names) { suggestion ->
            AssistChip(onClick = {
                apply(suggestion)
            }, label = { Text(suggestion) }, enabled = !state.locked)
        }
    }
}

@Composable
internal fun AmountKeyboard(state: EntryUiState, change: (String) -> Unit) {
    val point = stringResource(R.string.symbol_dot)
    val keys = (1..9).map { it.toString() } + listOf(point, "0", "")
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        keys.chunked(3).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                line.forEach { digit ->
                    val amount = state.draft.amount
                    Surface(
                        onClick = {
                            change(
                                if (digit.isEmpty()) {
                                    amount.dropLast(1)
                                } else {
                                    amount +
                                        digit
                                }
                            )
                        },
                        enabled = !state.locked,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (digit.isEmpty()) {
                                Icon(
                                    painterResource(R.drawable.ic_action_erase),
                                    stringResource(R.string.backspace)
                                )
                            } else {
                                Text(digit, fontSize = 23.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateWheel(
    date: LocalDate,
    today: LocalDate,
    dismiss: () -> Unit,
    apply: (LocalDate) -> Unit
) {
    var epoch by rememberSaveable { mutableLongStateOf(date.toEpochDay()) }
    val value = LocalDate.ofEpochDay(epoch).coerceAtMost(today)
    fun move(year: Int, month: Int, day: Int) {
        val target = YearMonth.of(year, month)
        epoch = target.atDay(minOf(day, target.lengthOfMonth())).coerceAtMost(today).toEpochDay()
    }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = dismiss) {
                    Text(
                        stringResource(R.string.cancel),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(stringResource(R.string.choose_date))
                Button(onClick = { apply(value) }) { Text(stringResource(R.string.confirm)) }
            }
            val lastMonth = if (value.year == today.year) today.monthValue else 12
            val lastDay = if (YearMonth.from(value) ==
                YearMonth.from(today)
            ) {
                today.dayOfMonth
            } else {
                value.lengthOfMonth()
            }
            Row {
                Wheel(
                    Modifier.weight(1.3f),
                    LedgerCalendar.FIRST_DATE.year..today.year,
                    value.year,
                    R.string.year
                ) {
                    move(it, value.monthValue, value.dayOfMonth)
                }
                Wheel(Modifier.weight(1f), 1..lastMonth, value.monthValue, R.string.month_short) {
                    move(value.year, it, value.dayOfMonth)
                }
                Wheel(Modifier.weight(1f), 1..lastDay, value.dayOfMonth, R.string.day) {
                    move(value.year, value.monthValue, it)
                }
            }
            TextButton(onClick = {
                epoch = today.toEpochDay()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.reset_today),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun Wheel(
    modifier: Modifier,
    range: IntRange,
    value: Int,
    label: Int,
    select: (Int) -> Unit
) {
    AndroidView(
        modifier = modifier.height(170.dp),
        factory = { context ->
            NumberPicker(context).apply {
                descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                setFormatter { context.getString(label, it) }
            }
        },
        update = { picker ->
            picker.maxValue = range.last
            picker.minValue = range.first
            picker.wrapSelectorWheel = false
            picker.value = value
            picker.setOnValueChangedListener { _, _, next -> select(next) }
        }
    )
}
