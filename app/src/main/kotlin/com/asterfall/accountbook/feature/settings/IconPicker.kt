package com.asterfall.accountbook.feature.settings

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.AccountBookLoadingDialog
import com.asterfall.accountbook.ui.component.CategoryChoice
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.component.PillSwitch
import com.asterfall.accountbook.ui.icon.IconSourceDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val COLUMNS = 5

@Composable
internal fun IconPicker(
    editor: CategoryEditor,
    model: CategoryViewModel,
    modifier: Modifier,
    header: @Composable () -> Unit
) {
    val custom = CategoryIconKeys.isCustomKey(editor.iconKey)
    var mine by rememberSaveable { mutableStateOf(custom) }
    val library by model.library.collectAsStateWithLifecycle()
    val entries = remember(library) { library.orEmpty().associateBy { it.meta.iconKey } }
    val rows = remember(mine, entries) {
        (if (mine) entries.keys else CategoryIconKeys.selectable).chunked(COLUMNS)
    }
    val state = rememberLazyListState()
    val open = rememberImport(model) {
        mine = true
        state.requestScrollToItem(0)
    }
    IconList(modifier.fillMaxWidth(), state, Arrangement.spacedBy(6.dp)) {
        item { header() }
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PillSwitch(R.string.icon_builtin, R.string.icon_mine, mine, !editor.saving) {
                    mine = it
                }
                TextButton(onClick = open, enabled = !editor.saving) {
                    Text(stringResource(R.string.icon_import))
                }
            }
        }
        if (custom) {
            item {
                IconPreviews { type -> CategoryIcon(editor.iconKey, type, editor.mode) }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ModeSwitch(editor.mode) { model.selectIcon(editor.iconKey, it) }
                    entries[editor.iconKey]?.let { DeleteIcon(it, model) }
                }
            }
        }
        if (mine && library?.isEmpty() == true) item { Text(stringResource(R.string.icon_empty)) }
        items(rows.size) { index ->
            IconRow(rows[index], index, editor, entries) { key, mode ->
                model.selectIcon(key, mode)
                if (mine) state.requestScrollToItem(0)
            }
        }
    }
}

@Composable
private fun IconRow(
    keys: List<String>,
    row: Int,
    editor: CategoryEditor,
    entries: Map<String, CustomIconEntry>,
    select: (String, IconDisplayMode) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        keys.forEachIndexed { column, key ->
            val label = stringResource(R.string.category_icon, row * COLUMNS + column + 1)
            val active = key == editor.iconKey
            val default = entries[key]?.meta?.defaultDisplayMode ?: IconDisplayMode.FOLLOW_THEME
            val mode = if (active) editor.mode else default
            CategoryChoice(
                Modifier.weight(1f).padding(2.dp).heightIn(min = 48.dp).semantics {
                    contentDescription = label
                },
                active,
                { select(key, mode) }
            ) { CategoryIcon(key, editor.type, mode) }
        }
        val spare = COLUMNS - keys.size
        if (spare > 0) Spacer(Modifier.weight(spare.toFloat()))
    }
}

@Composable
internal fun DeleteIcon(entry: CustomIconEntry, model: CategoryViewModel) {
    var confirm by remember(entry.meta.iconKey) { mutableStateOf(false) }
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val categories by model.items.collectAsStateWithLifecycle()
    TextButton(onClick = { confirm = true }, enabled = !busy && categories != null) {
        Text(stringResource(R.string.icon_delete))
    }
    if (confirm) {
        AccountBookDialog(
            dismiss = { confirm = false },
            confirm = DialogAction(R.string.icon_delete, dangerous = true) {
                confirm = false
                model.deleteIcon(entry)
            }
        ) {
            val users by model.iconUsers.collectAsStateWithLifecycle()
            val key = entry.meta.iconKey
            val originals = remember(categories, key) {
                categories.orEmpty().originalOnlyUsers(key)
            }
            IconDeleteMessage(users[key].orEmpty(), originals)
        }
    }
}

@Composable
internal fun rememberImport(model: CategoryViewModel, imported: () -> Unit): () -> Unit {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    source = IconSourceDecoder.decode(context, uri)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    model.invalidIcon()
                } finally {
                    busy = false
                }
            }
        }
    }
    if (busy) AccountBookLoadingDialog(stringResource(R.string.loading))
    source?.let { bitmap ->
        IconCropDialog(bitmap, dismiss = { source = null }) { bytes, default, mode ->
            source = null
            model.importIcon(bytes, default, mode, onImported = imported)
        }
    }
    return { picker.launch(IconSourceDecoder.types) }
}
