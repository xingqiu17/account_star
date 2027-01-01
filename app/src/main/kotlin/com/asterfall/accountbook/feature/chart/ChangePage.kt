package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.ChangeReport
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.component.ThreeWaySwitch

@Composable
internal fun ResetAnalysisDialog(dismiss: () -> Unit, confirm: () -> Unit) {
    AccountBookDialog(
        dismiss,
        DialogAction(R.string.change_reset_ok, click = confirm),
        stringResource(R.string.change_reset_title)
    ) { Text(stringResource(R.string.change_reset_body)) }
}

@Composable
internal fun ChangePage(
    model: ChangeViewModel,
    period: ChartPeriod,
    edit: (Long) -> Unit,
    moving: () -> Boolean
) {
    val (handle, month, today) = period
    val window = model.window
    if (window == null || !model.matches(handle, month, today)) {
        Loading()
        return
    }
    key(window.spans, window.mode) {
        val report = model.report?.takeIf { it.window == window }
        var unchanged by rememberSaveable { mutableStateOf(false) }
        val list = rememberLazyListState()
        TrackAnalysisScroll(list, model.motion.overview)
        IconList(
            Modifier.fillMaxSize().testTag("change-overview"),
            state = list,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            moving = moving
        ) {
            item("range") {
                RangeHeader(window, model) { model.bind(handle, month, today, it) }
            }
            when {
                model.failed -> item("error") { Retry(R.string.read_error, model::retry) }

                report == null -> item("loading") { Loading() }

                else -> {
                    item("overview") { Overview(report, model) }
                    if (report.comparable) {
                        highlights(report, model)
                        changes(report, model, unchanged) { unchanged = !unchanged }
                    }
                }
            }
        }
        if (report != null) ChangeDialogs(report, model, edit)
    }
}

@Composable
private fun RangeHeader(window: ChangeWindow, model: ChangeViewModel, select: (Baseline) -> Unit) {
    var pending by remember { mutableStateOf<Baseline?>(null) }
    val previous = if (window.ongoing) R.string.change_previous else R.string.change_whole
    Column(Modifier.fillMaxWidth().chartCard().padding(10.dp)) {
        ThreeWaySwitch(
            listOf(previous, R.string.change_three, R.string.change_six),
            window.mode.ordinal
        ) {
            val next = Baseline.entries[it]
            if (next != window.mode) {
                if (model.adjusted) pending = next else select(next)
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Note(window.ranges()) }
            ChangeButton(
                R.string.change_adjust,
                model.report != null && model.ready
            ) {
                model.adjust()
            }
        }
        window.omitted?.let {
            val days = if (it.first == it.last) it.first.toString() else "${it.first}～${it.last}"
            Note(stringResource(R.string.change_omitted, window.month.monthValue, days))
        }
    }
    pending?.let {
        ResetAnalysisDialog({ pending = null }) {
            pending = null
            select(it)
        }
    }
}

@Composable
internal fun ChangeButton(label: Int, enabled: Boolean = true, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun LazyListScope.highlights(report: ChangeReport, model: ChangeViewModel) {
    when {
        report.total.current.count == 0L || report.total.prior.count == 0L -> return

        report.sparse -> item("sparse") { Note(stringResource(R.string.change_sparse)) }

        report.findings.isEmpty() -> item("none") { Note(stringResource(R.string.change_none)) }

        else -> {
            item("highlights") { SectionLabel(R.string.change_highlights) }
            items(report.findings, key = { "finding-${it.group.category.id}" }) { finding ->
                Column(
                    Modifier.fillMaxWidth().chartCard().clickable {
                        model.detail = finding.evidence
                    }.padding(14.dp),
                    Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(finding.title(), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Disclosure()
                    }
                    Note(finding.explanation(report.window))
                }
            }
        }
    }
}

private fun LazyListScope.changes(
    report: ChangeReport,
    model: ChangeViewModel,
    unchanged: Boolean,
    toggle: () -> Unit
) {
    if (report.categories.isEmpty()) return
    item("groups") {
        val single = report.window.mode == Baseline.PREVIOUS
        SectionLabel(if (single) R.string.change_groups else R.string.change_group_averages)
    }
    for ((direction, rows) in report.ranking) {
        if (rows.isEmpty()) continue
        item("section-$direction") {
            if (direction == 0) {
                TextButton(onClick = toggle) {
                    val label = if (unchanged) R.string.change_hide else R.string.change_unchanged
                    Text(
                        if (unchanged) stringResource(label) else stringResource(label, rows.size),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                val label = if (direction >
                    0
                ) {
                    R.string.change_increases
                } else {
                    R.string.change_decreases
                }
                val sum = if (direction > 0) report.increases else report.decreases
                Note(stringResource(R.string.change_value, stringResource(label), sum.amount()))
            }
        }
        if (direction != 0 || unchanged) {
            items(rows, key = { it.category.id }) { row ->
                ChangeRow(row.category.name, row.stats, row.category) {
                    model.detail = Evidence(row.category.id)
                }
            }
        }
    }
}

@Composable
internal fun ChangeRow(
    name: String,
    stats: ExpenseComparison,
    category: Category? = null,
    click: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().chartCard().clickable(onClick = click).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        category?.let { CategoryIcon(it) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(name, fontWeight = FontWeight.Medium)
            Note(
                stringResource(
                    R.string.change_row,
                    stats.baseline.amount(),
                    AmountRules.display(stats.current.totalFen),
                    stats.delta.signed()
                )
            )
        }
        Disclosure()
    }
}

@Composable
private fun Disclosure() {
    Icon(
        painterResource(R.drawable.ic_action_chevron_right),
        stringResource(R.string.view_details),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun SectionLabel(label: Int) {
    Text(
        stringResource(label),
        Modifier.padding(top = 8.dp, bottom = 2.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
}
