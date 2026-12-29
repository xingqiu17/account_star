package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CustomIconEntry
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.CategoryChoice
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.LocalIconMotion

@Composable
internal fun CustomIconManager(model: CategoryViewModel) {
    val library by model.library.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        val count = library?.size
        if (count == null) {
            Text(stringResource(R.string.icon_mine))
        } else {
            Text(stringResource(R.string.icon_manager, count))
        }
    }
    if (open) {
        AccountBookBottomSheet({ open = false }, stringResource(R.string.icon_mine)) {
            CustomIconManagerSheet(model, library.orEmpty())
        }
    }
}

@Composable
private fun CustomIconManagerSheet(model: CategoryViewModel, entries: List<CustomIconEntry>) {
    val users by model.iconUsers.collectAsStateWithLifecycle()
    val error by model.libraryError.collectAsStateWithLifecycle()
    val busy by model.libraryBusy.collectAsStateWithLifecycle()
    val state = rememberLazyGridState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = entries.firstOrNull { it.meta.iconKey == selected }
    val import = rememberImport(model) { state.requestScrollToItem(0) }
    val moving = remember(state) { { state.isScrollInProgress } }
    CompositionLocalProvider(LocalIconMotion provides moving) {
        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.padding(horizontal = 16.dp), state) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    TextButton(onClick = import, enabled = !busy) {
                        Text(stringResource(R.string.icon_import))
                    }
                    error?.let { CategoryError(it, TransactionType.EXPENSE) }
                    if (entries.isEmpty()) Text(stringResource(R.string.icon_empty))
                    if (current != null) {
                        val meta = current.meta
                        IconPreviews { type ->
                            CategoryIcon(meta.iconKey, type, meta.defaultDisplayMode)
                        }
                        DeleteIcon(current, model)
                    }
                }
            }
            if (current != null) {
                val categories = users[current.meta.iconKey].orEmpty()
                items(categories.size, span = { GridItemSpan(maxLineSpan) }) { index ->
                    IconUser(categories[index])
                }
            }
            itemsIndexed(entries, key = { _, entry -> entry.meta.iconKey }) { index, entry ->
                val key = entry.meta.iconKey
                ManagerIcon(entry, index, users[key].orEmpty().size, entry == current) {
                    selected = key
                    state.requestScrollToItem(0)
                }
            }
        }
    }
}

@Composable
private fun ManagerIcon(
    entry: CustomIconEntry,
    index: Int,
    count: Int,
    active: Boolean,
    select: () -> Unit
) {
    val label = stringResource(R.string.category_icon, index + 1)
    val cell = Modifier.padding(2.dp).semantics { contentDescription = label }
    CategoryChoice(cell, active, select) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CategoryIcon(entry.meta.iconKey, TransactionType.EXPENSE, entry.meta.defaultDisplayMode)
            val status = if (count == 0) {
                stringResource(R.string.icon_unused)
            } else {
                stringResource(R.string.icon_usage, count)
            }
            Text(status, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun IconUser(category: Category) {
    val format = if (category.isEnabled) R.string.icon_user else R.string.icon_user_disabled
    Text(stringResource(format, category.name, stringResource(category.type.label)))
}

@Composable
internal fun IconDeleteMessage(current: List<Category>, originals: List<Category>) {
    if (current.isEmpty() && originals.isEmpty()) {
        Text(stringResource(R.string.icon_delete_confirm))
    }
    if (current.isNotEmpty()) {
        Text(stringResource(R.string.icon_delete_users, current.size))
        current.forEach { IconUser(it) }
        Text(stringResource(R.string.icon_delete_effect))
    }
    if (originals.isNotEmpty()) {
        Text(stringResource(R.string.icon_delete_originals, originals.size))
        originals.forEach { IconUser(it) }
        Text(stringResource(R.string.icon_delete_original_effect))
    }
}
