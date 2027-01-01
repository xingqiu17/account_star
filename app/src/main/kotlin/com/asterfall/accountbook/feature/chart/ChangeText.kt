package com.asterfall.accountbook.feature.chart

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.change.ExpenseSpan
import com.asterfall.accountbook.domain.change.Fraction
import com.asterfall.accountbook.domain.change.perEntry
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.ui.theme.tabularNumbers
import java.time.YearMonth

private const val PERCENT = 100L

internal fun Fraction.oneDecimal(): String = decimal(1).stripTrailingZeros().toPlainString()
internal fun Fraction.percent(): String? {
    val value = (this * Fraction(PERCENT)).decimal(1)
    if (value.signum() == 0) return null
    return value.stripTrailingZeros().toPlainString().replace("-", "−") + "%"
}

@Composable
internal fun Fraction.amount(): String = if (sign != 0 && rounded() == 0L) {
    stringResource(R.string.change_small)
} else {
    AmountRules.display(rounded())
}

@Composable
internal fun Fraction.signed(): String = when (sign) {
    1 -> "+" + amount()
    -1 -> "−" + abs().amount()
    else -> AmountRules.display(0)
}

@Composable
internal fun YearMonth.label() = stringResource(R.string.month_label, year, monthValue)

@Composable
internal fun ExpenseSpan.rangeLabel() =
    stringResource(R.string.change_range, month.year, month.monthValue, days)

@Composable
internal fun ChangeWindow.priorLabel(): String {
    val label = if (mode == Baseline.PREVIOUS) R.string.change_prior else R.string.change_monthly
    return stringResource(label)
}

@Composable
internal fun ChangeWindow.ranges(): String {
    val first = previous.last().month.label()
    val last = previous.first().month.label()
    val prior = when {
        mode == Baseline.PREVIOUS -> previous.first().rangeLabel()
        ongoing -> stringResource(R.string.change_ranges, first, last, current.days)
        else -> stringResource(R.string.change_full_ranges, first, last)
    }
    return stringResource(R.string.change_periods, current.rangeLabel(), prior)
}

@Composable
internal fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium.tabularNumbers(),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun ExpenseComparison.metrics(label: String, now: Boolean): String {
    val side = if (now) current else prior
    val amount = if (now) AmountRules.display(side.totalFen) else baseline.amount()
    val count = if (now) side.count.toString() else baselineCount.oneDecimal()
    val mean = side.perEntry?.let { stringResource(R.string.summary_yuan, it.amount()) }
        ?: stringResource(R.string.change_unknown)
    return stringResource(R.string.change_stats, label, amount, count, mean)
}
