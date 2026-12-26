package com.asterfall.accountbook.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.CategoryChoice
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.TypeSwitch
import com.asterfall.accountbook.ui.component.rememberMotionDisabled

private val TransactionType.label get() =
    if (this == TransactionType.EXPENSE) R.string.expense else R.string.income

@Composable
internal fun CategoryScreen(
    handle: LedgerHandle,
    initial: TransactionType,
    warm: List<Category>,
    fault: (AppError) -> Unit,
    back: () -> Unit
) {
    val model: CategoryViewModel = hiltViewModel()
    val loaded by model.items.collectAsStateWithLifecycle()
    val items = loaded ?: warm
    val motionDisabled = rememberMotionDisabled()
    var gridReady by remember { mutableStateOf(motionDisabled) }
    if (!gridReady) LaunchedEffect(Unit) { withFrameNanos { gridReady = true } }
    val preview by model.preview.collectAsStateWithLifecycle()
    val orderError by model.orderError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(orderError) {
        if (orderError != null) {
            Toast.makeText(context, R.string.order_failed, Toast.LENGTH_SHORT).show()
            model.orderError.value = null
        }
    }
    val editor by model.editor.collectAsStateWithLifecycle()
    val error by model.fault.collectAsStateWithLifecycle()
    LaunchedEffect(handle) { model.attach(handle) }
    LaunchedEffect(error) { error?.let(fault) }
    var type by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        CategoryBar(type, back, { type = it }) { model.edit(type) }
        if (gridReady || motionDisabled) {
            key(type) {
                val (enabled, disabled) = remember(items, preview, type) {
                    categorySections(items, preview, type)
                }
                SortableCategories(type, enabled, disabled, model, motionDisabled)
            }
        }
    }
    editor?.let { key(it.item?.id) { EditorSheet(it, model) } }
}

internal fun categorySections(
    items: List<Category>,
    preview: List<Category>?,
    type: TransactionType
): Pair<List<Category>, List<Category>> {
    val (active, inactive) = items.filter {
        it.type == type && !SystemCategories.isSystemHidden(it)
    }.partition { it.isEnabled }
    // 两个状态可能分帧到达，不能让旧预览和停用区共用同一个网格键。
    val order = preview?.takeIf { it.firstOrNull()?.type == type && it.matchesActive(active) }
    return (order ?: active) to inactive
}

@Composable
internal fun CategoryBar(
    type: TransactionType,
    back: () -> Unit,
    switch: (TransactionType) -> Unit,
    addLabel: Int = R.string.new_category,
    add: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = back) {
            Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            TypeSwitch(type, select = switch)
        }
        FilledTonalButton(onClick = add, contentPadding = PaddingValues(12.dp, 6.dp)) {
            Text(stringResource(addLabel))
        }
    }
}

@Composable
private fun Action(label: Int, click: () -> Unit) {
    TextButton(onClick = click) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun EditorSheet(editor: CategoryEditor, model: CategoryViewModel) {
    val category = editor.item
    var name by rememberSaveable { mutableStateOf(category?.name.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(category?.iconKey.orEmpty()) }
    var disabling by rememberSaveable { mutableStateOf(false) }
    AccountBookBottomSheet(model::dismiss, stringResource(editor.type.label)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text(stringResource(R.string.category_name)) },
                enabled = !editor.saving,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (category == null) {
                Text(stringResource(R.string.category_lock))
                IconPicker(editor.type, icon) { icon = it }
            } else {
                CategoryIcon(category)
                editor.transactionCount?.let { Text(stringResource(R.string.category_detail, it)) }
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
                    Text(stringResource(if (category == null) R.string.save else R.string.rename))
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
        stringResource(R.string.disable_title, requireNotNull(editor.item).name)
    }
    val cancel = { if (enable) model.dismiss() else close() }
    AccountBookDialog(
        dismiss = cancel,
        title = message,
        confirm = DialogAction(if (enable) R.string.enable_again else R.string.disable) {
            close()
            model.setEnabled(enable)
        }
    ) { if (!enable) Text(stringResource(R.string.disable_detail)) }
}

@Composable
private fun IconPicker(type: TransactionType, icon: String, select: (String) -> Unit) {
    CategoryIconKeys.selectable.chunked(5).forEachIndexed { row, keys ->
        Row(Modifier.fillMaxWidth()) {
            keys.forEachIndexed { column, key ->
                val label = stringResource(R.string.category_icon, row * 5 + column + 1)
                CategoryChoice(
                    Modifier.weight(1f).padding(2.dp).heightIn(min = 48.dp)
                        .semantics { contentDescription = label },
                    key == icon,
                    { select(key) }
                ) { CategoryIcon(key, type) }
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
