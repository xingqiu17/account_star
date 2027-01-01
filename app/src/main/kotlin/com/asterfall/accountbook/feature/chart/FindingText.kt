package com.asterfall.accountbook.feature.chart

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.ChangeRule
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.change.Finding
import com.asterfall.accountbook.domain.change.perEntry
import com.asterfall.accountbook.domain.rule.AmountRules

@Composable
internal fun Finding.title(): String {
    val stats = group.stats
    val category = group.category.name
    return when (rule) {
        ChangeRule.COUNT -> stringResource(
            if (stats.countDelta.sign > 0) R.string.change_more else R.string.change_less,
            category,
            stats.countDelta.abs().oneDecimal()
        )

        ChangeRule.AVERAGE -> {
            val difference =
                requireNotNull(stats.current.perEntry) - requireNotNull(stats.prior.perEntry)
            stringResource(
                if (difference.sign > 0) R.string.change_higher else R.string.change_lower,
                category,
                difference.abs().amount()
            )
        }

        ChangeRule.FREQUENT -> stringResource(
            R.string.change_frequent,
            category,
            requireNotNull(name).name,
            requireNotNull(name).stats.current.count
        )

        else -> stringResource(
            if (direction > 0) R.string.change_up else R.string.change_down,
            category,
            stats.delta.abs().amount()
        )
    }
}

@Composable
private fun ExpenseComparison.singleSideText(label: String) = if (prior.count == 0L) {
    stringResource(R.string.change_only_now, AmountRules.display(current.totalFen))
} else {
    stringResource(R.string.change_only_before, label, baseline.amount())
}

@Composable
private fun Finding.nameText(label: String): String {
    val item = requireNotNull(name)
    val stats = item.stats
    if (group.stats.singleSide) {
        val side = if (direction > 0) stringResource(R.string.change_current) else label
        return stringResource(
            R.string.change_named_side,
            group.stats.singleSideText(label),
            side,
            item.name,
            impact.abs().amount()
        )
    }
    return stringResource(
        if (direction > 0) R.string.change_name_up else R.string.change_name_down,
        item.name,
        stats.baselineCount.oneDecimal(),
        stats.current.count.toString(),
        label,
        impact.abs().amount()
    )
}

@Composable
internal fun Finding.explanation(window: ChangeWindow): String {
    val stats = group.stats
    val label = window.priorLabel()
    return when (rule) {
        ChangeRule.CATEGORY -> stringResource(
            R.string.change_before_after,
            label,
            stats.baseline.amount(),
            AmountRules.display(stats.current.totalFen)
        )

        ChangeRule.NAME -> nameText(label)

        ChangeRule.COUNT, ChangeRule.AVERAGE -> stringResource(
            R.string.change_pattern,
            label,
            stats.baselineCount.oneDecimal(),
            stats.current.count.toString(),
            requireNotNull(stats.prior.perEntry).amount(),
            requireNotNull(stats.current.perEntry).amount()
        )

        ChangeRule.LARGE -> {
            val prefix = if (stats.singleSide) stats.singleSideText(label) else ""
            prefix +
                stringResource(
                    R.string.change_large,
                    requireNotNull(record).date.toString(),
                    impact.amount()
                )
        }

        ChangeRule.ONE_SIDE -> stats.singleSideText(label)

        ChangeRule.FREQUENT -> {
            val side = requireNotNull(name).stats.current
            stringResource(
                R.string.change_small_payments,
                AmountRules.display(side.totalFen),
                requireNotNull(side.perEntry).amount()
            )
        }
    }
}
