package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryItem
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.ui.component.CategoryIcon

private val TransactionType.label get() =
    if (this == TransactionType.EXPENSE) R.string.expense else R.string.income

@Composable
internal fun CategoryScreen(
    handle: LedgerHandle,
    initial: TransactionType,
    fault: (AppError) -> Unit,
    back: () -> Unit
) {
    val model: CategoryViewModel = hiltViewModel()
    val items by model.items.collectAsStateWithLifecycle()
    val editor by model.editor.collectAsStateWithLifecycle()
    val error by model.fault.collectAsStateWithLifecycle()
    LaunchedEffect(handle) { model.attach(handle) }
    LaunchedEffect(error) { error?.let(fault) }
    var type by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Action(R.string.back, back)
            TransactionType.entries.forEach { option ->
                if (type == option) {
                    Button(onClick = {}, modifier = Modifier.semantics { selected = true }) {
                        Text(stringResource(option.label))
                    }
                } else {
                    Action(option.label) { type = option }
                }
            }
            Action(R.string.new_category) { model.edit(type) }
        }
        key(type) {
            LazyVerticalGrid(GridCells.Adaptive(76.dp)) {
                val rows = items.filter { it.category.type == type }
                section(R.string.enabled_categories, rows.filter { it.category.isEnabled }, model)
                section(
                    R.string.disabled_categories,
                    rows.filterNot {
                        it.category.isEnabled
                    },
                    model
                )
            }
        }
    }
    editor?.let { EditorSheet(it, model) }
}

private fun LazyGridScope.section(title: Int, rows: List<CategoryItem>, model: CategoryViewModel) {
    item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(title) }
    items(rows, key = { it.category.id }) { item ->
        Column(
            Modifier.clickable { model.edit(item.category.type, item) }.padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CategoryIcon(item.category)
            Text(item.category.name)
        }
    }
}

@Composable
private fun Action(label: Int, click: () -> Unit) {
    TextButton(onClick = click) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorSheet(editor: CategoryEditor, model: CategoryViewModel) {
    val item = editor.item
    val category = item?.category
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(category?.iconKey.orEmpty()) }
    var disabling by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = model::dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(editor.type.label), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                name,
                { name = it },
                label = { Text(stringResource(R.string.category_name)) },
                enabled = !editor.saving,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (item == null) {
                Text(stringResource(R.string.category_lock))
                IconPicker(editor.type, icon) { icon = it }
            } else {
                CategoryIcon(item.category)
                Text(stringResource(R.string.category_detail, item.transactionCount))
            }
            editor.error?.let { CategoryError(it, editor.type) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Action(R.string.cancel, model::dismiss)
                if (category?.isEnabled == true) {
                    Action(R.string.disable) { disabling = true }
                } else if (category != null) {
                    Action(R.string.enable_again) { model.setEnabled(true) }
                }
                Button(onClick = { model.submit(name, icon) }, enabled = !editor.saving) {
                    Text(stringResource(if (item == null) R.string.save else R.string.rename))
                }
            }
        }
    }
    if (disabling || editor.duplicate != null) {
        ConfirmCategory(editor, model) { disabling = false }
    }
}

@Composable
private fun ConfirmCategory(editor: CategoryEditor, model: CategoryViewModel, close: () -> Unit) {
    val enable = editor.duplicate != null
    val message = if (enable) {
        stringResource(R.string.duplicate_disabled)
    } else {
        stringResource(R.string.disable_title, requireNotNull(editor.item).category.name)
    }
    val cancel = { if (enable) model.dismiss() else close() }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(message) },
        text = { if (!enable) Text(stringResource(R.string.disable_detail)) },
        confirmButton = {
            Action(if (enable) R.string.enable_again else R.string.disable) {
                close()
                model.setEnabled(enable)
            }
        },
        dismissButton = { Action(R.string.cancel, cancel) }
    )
}

@Composable
private fun IconPicker(type: TransactionType, icon: String, select: (String) -> Unit) {
    CategoryIconKeys.all.chunked(5).forEachIndexed { row, keys ->
        Row(Modifier.fillMaxWidth()) {
            keys.forEachIndexed { column, key ->
                val label = stringResource(R.string.category_icon, row * 5 + column + 1)
                Column(
                    Modifier.weight(1f).clickable { select(key) }.semantics {
                        contentDescription = label
                        selected = key == icon
                    }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CategoryIcon(key, type)
                    if (key == icon) Text(stringResource(R.string.selected_symbol))
                }
            }
        }
    }
}

@Composable
private fun CategoryError(error: AppError, type: TransactionType) {
    val text = when (error) {
        AppError.LAST_ENABLED_CATEGORY -> stringResource(
            R.string.last_category,
            stringResource(type.label)
        )

        AppError.CATEGORY_DUPLICATE -> stringResource(R.string.duplicate_category)

        AppError.INVALID_ICON -> stringResource(R.string.choose_icon)

        AppError.NAME_TOO_LONG -> stringResource(R.string.category_limit)

        AppError.EMPTY_NAME -> stringResource(R.string.name_empty)

        AppError.INVALID_NAME_CHARACTER -> stringResource(R.string.name_invalid)

        AppError.NO_SPACE -> stringResource(R.string.no_space)

        else -> stringResource(R.string.operation_failed)
    }
    Text(text, color = MaterialTheme.colorScheme.error)
}
