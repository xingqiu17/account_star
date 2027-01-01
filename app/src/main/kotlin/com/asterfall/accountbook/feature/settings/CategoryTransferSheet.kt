package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.acceptsTransferFrom
import com.asterfall.accountbook.domain.repository.removalError
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile
import com.asterfall.accountbook.ui.component.DialogAction

@Composable
internal fun TransferSheet(
    draft: TransferDraft,
    dismiss: () -> Unit,
    submit: (Boolean, Long) -> Unit
) {
    var all by rememberSaveable { mutableStateOf(false) }
    var targetId by rememberSaveable { mutableStateOf<Long?>(null) }
    val target = draft.targets.firstOrNull { it.id == targetId }
    val changes = draft.scope(all).filterNot { it.categoryId == targetId }
    AccountBookBottomSheet(dismiss, stringResource(R.string.category_transfer)) {
        CategoryGrid(Modifier.weight(1f, fill = false)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                TransferScope(draft, all) { all = it }
            }
            items(draft.targets, key = { it.id }) { category ->
                CategoryGridTile(category, category.id == targetId) {
                    if (!draft.saving) targetId = category.id
                }
            }
        }
        Column(Modifier.padding(16.dp, 8.dp)) {
            if (target != null) Text(stringResource(R.string.transfer_target_name, target.name))
            Text(
                stringResource(
                    R.string.transfer_total,
                    changes.sumOf { it.count },
                    AmountRules.display(changes.sumOf { it.fen })
                ),
                style = MaterialTheme.typography.titleMedium
            )
            draft.error?.let { CategoryError(it, draft.source.type) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = dismiss, enabled = !draft.saving) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = { target?.let { submit(all, it.id) } },
                    enabled = target != null && !draft.saving
                ) { Text(stringResource(R.string.transfer_confirm)) }
            }
        }
    }
}

@Composable
private fun TransferScope(draft: TransferDraft, all: Boolean, change: (Boolean) -> Unit) {
    Column(Modifier.padding(vertical = 12.dp).selectableGroup()) {
        Text(draft.row.name, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.transfer_source, draft.source.name),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf(false, true).forEach { across ->
            val label = if (across) R.string.transfer_all_scope else R.string.transfer_current_scope
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(all == across, !draft.saving, Role.RadioButton) { change(across) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RadioButton(selected = across == all, onClick = null, enabled = !draft.saving)
                Text(stringResource(label, draft.scope(across).sumOf { it.count }))
            }
        }
        val title = if (draft.targets.isEmpty()) {
            R.string.transfer_no_target
        } else {
            R.string.transfer_target
        }
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun RemoveCategoryDialog(
    editor: CategoryEditor,
    categories: List<Category>,
    dismiss: () -> Unit,
    remove: (Long?) -> Unit
) {
    val source = requireNotNull(editor.item)
    val count = requireNotNull(editor.transactionCount)
    val targets = categories.filter { it.acceptsTransferFrom(source) }
    val active = categories.count { it.type == source.type && it.isEnabled }
    val error = source.removalError(active, editor.usage?.mapped == true)
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val target = targets.firstOrNull { it.id == selected }
    val label = if (count == 0) R.string.delete_entry else R.string.category_delete_confirm
    val ready = !editor.saving && (count == 0 || target != null)
    AccountBookDialog(
        dismiss = dismiss,
        title = stringResource(R.string.category_delete_title, source.name),
        confirm = if (error == null) {
            DialogAction(label, enabled = ready, dangerous = true) { remove(target?.id) }
        } else {
            DialogAction(R.string.confirm, click = dismiss)
        },
        cancelLabel = if (error == null) R.string.cancel else null
    ) {
        when {
            error != null -> CategoryError(error, source.type)

            count == 0 -> Text(stringResource(R.string.category_delete_empty))

            else -> {
                Text(stringResource(R.string.category_delete_move, count))
                CategoryGrid(Modifier.heightIn(max = 260.dp)) {
                    items(targets, key = { it.id }) { category ->
                        CategoryGridTile(category, category.id == selected) {
                            selected = category.id
                        }
                    }
                }
                if (target != null) Text(stringResource(R.string.transfer_target_name, target.name))
            }
        }
    }
}
