package com.asterfall.accountbook.feature.capture

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.feature.settings.CategoryBar
import com.asterfall.accountbook.feature.settings.SettingsCard
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.CategoryChoice
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.IconList

@Composable
internal fun CaptureMappingScreen(
    handle: LedgerHandle,
    fault: (AppError) -> Unit,
    back: () -> Unit
) {
    val model: CaptureMappingViewModel = hiltViewModel()
    val type by model.type.collectAsStateWithLifecycle()
    val rows by model.rows.collectAsStateWithLifecycle()
    val all by model.all.collectAsStateWithLifecycle()
    val editor by model.editor.collectAsStateWithLifecycle()
    val error by model.fault.collectAsStateWithLifecycle()
    LaunchedEffect(handle) { model.attach(handle) }
    LaunchedEffect(error) { error?.let(fault) }
    Column(Modifier.safeDrawingPadding()) {
        CategoryBar(type, back, { model.type.value = it }, R.string.mapping_new) { model.edit() }
        IconList(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (rows.isEmpty()) item { Text(stringResource(R.string.mapping_empty)) }
            items(rows, key = { it.id }) { row ->
                MappingRow(row, all[row.targetCategoryId]) { model.edit(row) }
            }
        }
    }
    editor?.let { MappingSheet(it, model, all) }
}

@Composable
private fun MappingRow(row: CaptureMapping, category: Category?, edit: () -> Unit) {
    SettingsCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = edit).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (category != null) CategoryIcon(category, disabled = !category.isEnabled)
            Column(Modifier.weight(1f)) {
                Text(row.sourceName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    row.targetName ?: stringResource(R.string.mapping_original),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(category?.name ?: stringResource(R.string.mapping_keep))
                if (category?.isEnabled == false) MappingWarning(R.string.mapping_disabled)
            }
        }
    }
}

@Composable
private fun MappingSheet(
    editor: MappingEditor,
    model: CaptureMappingViewModel,
    all: Map<Long, Category>
) {
    val item = editor.item
    var source by rememberSaveable { mutableStateOf(item?.sourceName.orEmpty()) }
    var target by rememberSaveable { mutableStateOf(item?.targetName.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(item?.targetCategoryId) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val type by model.type.collectAsStateWithLifecycle()
    AccountBookBottomSheet(model::dismiss, stringResource(R.string.mappings)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MappingField(R.string.mapping_source, source, editor) { source = it }
            MappingField(R.string.mapping_target, target, editor) { target = it }
            Text(stringResource(R.string.mapping_category))
            val selected = all[category]
            if (selected?.isEnabled == false) {
                Text(
                    stringResource(R.string.mapping_fallback, selected.name),
                    color = MaterialTheme.colorScheme.error
                )
            }
            CategoryChoice(Modifier.fillMaxWidth().heightIn(min = 48.dp), category == null, {
                category = null
            }) { Text(stringResource(R.string.mapping_keep)) }
            val choices = all.values.filter { CaptureMappingRules.acceptsCategory(type, it) }
            CategoryGrid(Modifier.heightIn(max = 280.dp)) {
                items(choices) { entry ->
                    CategoryGridTile(entry, entry.id == category) { category = entry.id }
                }
            }
            editor.error?.let { MappingWarning(mappingError(it)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = model::dismiss) { Text(stringResource(R.string.cancel)) }
                if (item != null) {
                    TextButton(onClick = { deleting = true }, enabled = !editor.saving) {
                        MappingWarning(R.string.delete_entry)
                    }
                }
                Button(
                    onClick = { model.submit(source, target, category) },
                    enabled = !editor.saving
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }
    if (deleting) {
        AccountBookDialog(
            dismiss = { deleting = false },
            confirm = DialogAction(R.string.delete_entry, dangerous = true) {
                deleting = false
                model.remove()
            },
            title = stringResource(R.string.mapping_delete)
        ) { Text(stringResource(R.string.mapping_delete_hint)) }
    }
}

@Composable
private fun MappingField(
    label: Int,
    value: String,
    editor: MappingEditor,
    change: (String) -> Unit
) {
    val source = label == R.string.mapping_source
    val invalid = (source || NameRules.suggestion(value).isNotEmpty()) &&
        NameRules.entry(value) is AppResult.Failure
    val duplicate = source && editor.error == AppError.MAPPING_DUPLICATE
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        enabled = !editor.saving,
        label = { Text(stringResource(label)) },
        isError = editor.error != null && (invalid || duplicate),
        singleLine = true
    )
}

@Composable
private fun MappingWarning(label: Int) {
    Text(stringResource(label), color = MaterialTheme.colorScheme.error)
}

private fun mappingError(error: AppError) = when (error) {
    AppError.EMPTY_NAME -> R.string.mapping_required
    AppError.NAME_TOO_LONG -> R.string.mapping_length
    AppError.INVALID_NAME_CHARACTER -> R.string.mapping_character
    AppError.MAPPING_DUPLICATE -> R.string.mapping_duplicate
    AppError.TRANSACTION_CONFLICT -> R.string.mapping_conflict
    AppError.MAPPING_EMPTY_TARGET -> R.string.mapping_empty_target
    AppError.INVALID_CATEGORY -> R.string.mapping_invalid_category
    AppError.NO_SPACE -> R.string.no_space
    else -> R.string.mapping_failed
}
