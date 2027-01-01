package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.CategoryChange
import com.asterfall.accountbook.domain.change.ChangeReport
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.component.PillSwitch

private fun ChangeReport.focus(draft: ChangeDraft?, period: Int) =
    snapshot.large.find { it.id == draft?.focus && period == 0 }

@Composable
internal fun ChangeDialogs(report: ChangeReport, model: ChangeViewModel, edit: (Long) -> Unit) {
    val root = model.detail
    val draft = model.draft
    if (root == null && draft == null) return
    var nested by rememberSaveable(root) { mutableStateOf<String?>(null) }
    val holder = rememberSaveableStateHolder()
    val evidence = nested?.let { root?.copy(normalized = it) } ?: root
    fun close() {
        when {
            draft != null -> model.discard()
            nested != null -> nested = null
            else -> model.detail = null
        }
    }
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                EvidenceBar(model, evidence, ::close)
                val screen = when {
                    draft != null -> "draft"
                    nested != null -> "name"
                    else -> "root"
                }
                if (model.failed) Retry(R.string.read_error, model::retry)
                holder.SaveableStateProvider(screen) {
                    val detail = if (draft != null) null else evidence
                    EvidenceList(report, model, detail, edit) {
                        holder.removeState("name")
                        nested = it
                    }
                }
            }
        }
    }
}

@Composable
private fun EvidenceBar(model: ChangeViewModel, evidence: Evidence?, close: () -> Unit) {
    val selecting = model.draft != null
    val caption = if (selecting) R.string.change_adjust else R.string.change_rows
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ChangeButton(if (selecting) R.string.cancel else R.string.back, click = close)
        Text(stringResource(caption), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (!selecting) {
            ChangeButton(R.string.change_adjust, !model.loading && !model.failed) {
                model.adjust(evidence?.transactionId)
            }
        }
    }
}

@Composable
private fun EvidenceList(
    report: ChangeReport,
    model: ChangeViewModel,
    evidence: Evidence?,
    edit: (Long) -> Unit,
    openName: (String) -> Unit
) {
    val draft = model.draft
    val target = remember(report, evidence) { EvidenceTarget(report, evidence) }
    if (target.unavailable(draft)) {
        Note(stringResource(R.string.change_removed))
        return
    }
    var period by rememberSaveable {
        mutableIntStateOf(target.initialPeriod)
    }
    val focus = report.focus(draft, period)
    val filter = remember(report, period, evidence, focus) {
        report.filter(period, evidence, focus)
    }
    val pages = key(report, period, evidence) {
        remember(filter) { model.pages(filter) }.collectAsLazyPagingItems()
    }
    val state = rememberLazyListState()
    TrackAnalysisScroll(state, model.motion.evidence)
    var allNames by rememberSaveable { mutableStateOf(false) }
    // 首次计数前不让仅有标题的短列表覆盖系统保存的深分页位置。
    if (pages.itemCount == 0 && pages.loadState.refresh is LoadState.Loading) {
        Loading()
        return
    }
    Column(Modifier.fillMaxSize()) {
        IconList(Modifier.weight(1f).fillMaxWidth(), state, Arrangement.spacedBy(8.dp)) {
            if (draft != null) {
                item("notice") { AdjustmentNote(model) }
            } else {
                val group = requireNotNull(target.group)
                item("summary") {
                    CategoryContext(target, group)
                    val title = detailTitle(group, target.name?.name)
                    EvidenceSummary(report.window, requireNotNull(target.stats), title)
                }
                if (target.categoryOnly) {
                    names(group, allNames, { allNames = true }, openName)
                }
            }
            item("period") { PeriodChooser(report.window, period) { period = it } }
            if (focus != null) {
                item("focus") {
                    SectionLabel(R.string.change_focus)
                    SelectionRow(focus, requireNotNull(draft), model.ready)
                }
            }
            records(pages, draft, model, edit)
        }
        if (draft != null) DraftActions(draft, model)
    }
}

internal fun ChangeReport.filter(
    period: Int,
    evidence: Evidence?,
    focus: Transaction?
): EvidenceFilter {
    val spans = if (period == ALL_PREVIOUS) window.previous else listOf(window.spans[period])
    val target = if (period != 0) evidence?.copy(transactionId = null) else evidence
    val omitted = if (target != null) excluded.keys else setOfNotNull(focus?.id)
    return EvidenceFilter(spans, snapshot.revision, target, omitted)
}

@Composable
private fun EvidenceSummary(window: ChangeWindow, stats: ExpenseComparison, title: String) {
    Column(Modifier.fillMaxWidth().chartCard().padding(14.dp), Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Note(window.ranges())
        Text(stats.metrics(stringResource(R.string.change_current), true))
        Text(stats.metrics(window.priorLabel(), false))
        if (window.mode != Baseline.PREVIOUS) {
            Note(
                stringResource(
                    R.string.change_sum,
                    window.mode.months,
                    AmountRules.display(stats.prior.totalFen),
                    stats.prior.count
                )
            )
            window.previous.forEachIndexed { index, span ->
                val sum = stats.monthly[index + 1]
                Note(
                    stringResource(
                        R.string.change_month_row,
                        span.month.label(),
                        AmountRules.display(sum.totalFen),
                        sum.count
                    )
                )
            }
        }
    }
}

private const val PREVIEW_NAMES = 4

private fun LazyListScope.names(
    group: CategoryChange,
    expanded: Boolean,
    expand: () -> Unit,
    open: (String) -> Unit
) {
    item("names") { SectionLabel(R.string.change_names) }
    items(if (expanded) group.names else group.names.take(PREVIEW_NAMES), key = {
        "name-${it.normalized}"
    }) { item ->
        ChangeRow(item.name, item.stats) { open(item.normalized) }
    }
    if (!expanded && group.names.size > PREVIEW_NAMES) {
        item("more") {
            TextButton(onClick = expand) {
                Text(
                    stringResource(R.string.change_more_names, group.names.size),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun PeriodChooser(window: ChangeWindow, period: Int, select: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        PillSwitch(R.string.change_current, R.string.change_prior, period != 0) {
            select(if (it) ALL_PREVIOUS else 0)
        }
        if (period != 0 && window.mode != Baseline.PREVIOUS) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(period == ALL_PREVIOUS, {
                    select(ALL_PREVIOUS)
                }, { Text(stringResource(R.string.change_filter_all)) })
                window.previous.forEachIndexed { index, span ->
                    FilterChip(period == index + 1, {
                        select(index + 1)
                    }, { Text(span.month.label()) })
                }
            }
        }
    }
}
