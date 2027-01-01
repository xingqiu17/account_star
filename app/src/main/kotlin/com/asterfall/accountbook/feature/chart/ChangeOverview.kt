package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.ChangeReport
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.ui.theme.tabularNumbers

@Composable
internal fun Overview(report: ChangeReport, model: ChangeViewModel) {
    val stats = report.total
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().chartCard().padding(14.dp), Arrangement.spacedBy(6.dp)) {
        if (!report.hasCurrent) Text(stringResource(R.string.change_empty))
        if (report.missing.isNotEmpty()) {
            val missing = report.missing.map { it.label() }.joinToString("、")
            Text(stringResource(R.string.change_missing, missing))
        }
        if (report.comparable) NetChange(stats)
        Note(
            stringResource(
                R.string.change_value,
                stringResource(R.string.change_recorded),
                AmountRules.display(stats.current.totalFen)
            )
        )
        if (report.missing.isEmpty()) {
            Note(
                stringResource(
                    R.string.change_value,
                    report.window.priorLabel(),
                    stats.baseline.amount()
                )
            )
            if (expanded) ExpandedTotals(report)
            val toggle = if (expanded) R.string.change_hide else R.string.change_expand
            ChangeButton(toggle) { expanded = !expanded }
        }
        report.undefined?.let {
            Unclassified(it.current, R.string.change_current)
            Unclassified(it.prior, R.string.change_prior)
            if (report.caution) Text(stringResource(R.string.change_caution))
        }
        if (report.excluded.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.change_excluded, report.excluded.size),
                    Modifier.weight(1f)
                )
                ChangeButton(R.string.change_restore, !model.loading) {
                    model.applySelection(restore = true)
                }
            }
        }
    }
}

@Composable
private fun NetChange(stats: ExpenseComparison) {
    val headline = when (stats.delta.sign) {
        0 -> stringResource(R.string.change_flat)
        1 -> stringResource(R.string.change_net_up, stats.delta.amount())
        else -> stringResource(R.string.change_net_down, stats.delta.abs().amount())
    }
    Text(
        headline,
        style = MaterialTheme.typography.headlineSmall.tabularNumbers(),
        fontWeight = FontWeight.Bold
    )
    when {
        stats.current.count == 0L && stats.prior.count == 0L -> Note(
            stringResource(R.string.change_both_empty)
        )

        stats.current.count == 0L -> Note(stringResource(R.string.change_no_current))

        stats.prior.count == 0L -> Note(stringResource(R.string.change_no_prior))

        stats.delta.sign != 0 -> {
            val rate =
                requireNotNull(stats.rate).percent() ?: stringResource(R.string.change_small_rate)
            Note(stringResource(R.string.change_rate, rate))
        }
    }
}

@Composable
private fun ExpandedTotals(report: ChangeReport) {
    val stats = report.total
    val (now, before) = stats.daily(report.window)
    Text(stats.metrics(stringResource(R.string.change_current), true))
    Note(stringResource(R.string.change_per_day, now.amount()))
    Text(stats.metrics(report.window.priorLabel(), false))
    Note(stringResource(R.string.change_per_day, before.amount()))
}

@Composable
private fun Unclassified(stats: ExpenseSummary, side: Int) {
    if (stats.count > 0) {
        Note(
            stringResource(
                R.string.change_undefined,
                stringResource(side),
                stats.count,
                AmountRules.display(stats.totalFen)
            )
        )
    }
}
