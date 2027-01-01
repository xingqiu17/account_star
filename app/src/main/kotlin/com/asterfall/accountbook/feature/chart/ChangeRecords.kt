package com.asterfall.accountbook.feature.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.change.CategoryChange
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.ledger.LedgerDetail
import com.asterfall.accountbook.feature.ledger.Loading
import com.asterfall.accountbook.feature.ledger.Retry
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.theme.tabularNumbers

@Composable
internal fun CategoryContext(target: EvidenceTarget, group: CategoryChange) {
    if (target.name != null) {
        Note(
            stringResource(
                R.string.change_category_range,
                group.category.name,
                group.stats.baseline.amount(),
                AmountRules.display(group.stats.current.totalFen)
            )
        )
    }
}

@Composable
internal fun AdjustmentNote(model: ChangeViewModel) {
    Note(stringResource(R.string.change_scope_note))
    if (model.refreshed) Text(stringResource(R.string.change_refresh))
}

@Composable
internal fun detailTitle(group: CategoryChange, name: String?) = name?.let {
    stringResource(R.string.change_category_detail, group.category.name, it)
} ?: group.category.name

internal fun LazyListScope.records(
    pages: LazyPagingItems<Transaction>,
    draft: ChangeDraft?,
    model: ChangeViewModel,
    edit: (Long) -> Unit
) {
    when (pages.loadState.refresh) {
        is LoadState.Loading -> item("reading") { Loading() }

        is LoadState.Error -> item("retry") { Retry(R.string.read_error, pages::retry) }

        else -> if (pages.itemCount == 0) {
            item("empty") { Note(stringResource(R.string.no_matches)) }
        }
    }
    items(pages.itemCount, key = pages.itemKey { it.id }, contentType = { "record" }) { index ->
        val row = pages[index]
        if (row == null) {
            Spacer(Modifier.height(80.dp))
        } else {
            if (draft != null) {
                SelectionRow(row, draft, !model.loading && !model.failed)
            } else {
                Column {
                    Note(row.date.toString())
                    LedgerDetail(row, compact = true, edit = edit)
                }
            }
        }
    }
    if (pages.loadState.append is LoadState.Error) {
        item("again") {
            Retry(R.string.read_error, pages::retry)
        }
    }
}

@Composable
internal fun SelectionRow(row: Transaction, draft: ChangeDraft, enabled: Boolean) {
    val checked = row.id in draft.ids
    Row(
        Modifier.fillMaxWidth().chartCard(checked)
            .toggleable(checked, enabled, Role.Checkbox) { draft.toggle(row) }.padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CategoryIcon(row.category)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Note(stringResource(R.string.change_record, row.date.toString(), row.category.name))
            Text(row.name)
            Text(
                stringResource(R.string.summary_yuan, AmountRules.display(row.amount.fen)),
                style = MaterialTheme.typography.bodyLarge.tabularNumbers(),
                fontWeight = FontWeight.SemiBold
            )
        }
        Checkbox(checked, null, enabled = enabled)
    }
}

@Composable
internal fun DraftActions(draft: ChangeDraft, model: ChangeViewModel) {
    val enabled = !model.loading && !model.failed
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
            SelectionSummary(R.string.change_current, draft.current)
            SelectionSummary(R.string.change_prior, draft.previous)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ChangeButton(R.string.change_restore, enabled, draft::clear)
            Button(onClick = { model.applySelection() }, enabled = enabled) {
                Text(stringResource(R.string.change_apply))
            }
        }
    }
}

@Composable
private fun SelectionSummary(side: Int, total: ExpenseSummary) {
    Note(
        stringResource(
            R.string.change_selected,
            stringResource(side),
            total.count,
            AmountRules.display(total.totalFen)
        )
    )
}
