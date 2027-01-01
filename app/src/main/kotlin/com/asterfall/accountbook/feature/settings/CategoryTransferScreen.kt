package com.asterfall.accountbook.feature.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameGroup
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.SystemCategories
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.component.CategoryGrid
import com.asterfall.accountbook.ui.component.CategoryGridTile
import com.asterfall.accountbook.ui.component.CategoryIcon
import com.asterfall.accountbook.ui.component.IconList
import com.asterfall.accountbook.ui.component.TypeSwitch

@Composable
internal fun CategoryTransferScreen(
    handle: LedgerHandle,
    fault: (AppError) -> Unit,
    back: () -> Unit
) {
    val model: CategoryTransferViewModel = hiltViewModel()
    val filter by model.filter.collectAsStateWithLifecycle()
    val list by model.results.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val error by model.fault.collectAsStateWithLifecycle()
    val moved by model.moved.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    LaunchedEffect(handle) { model.attach(handle) }
    LaunchedEffect(error) { error?.let(fault) }
    moved?.let {
        val text = stringResource(R.string.transfer_success, it)
        LaunchedEffect(text) {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            model.moved.value = null
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        val result = list?.takeIf { it.filter.type == filter.type }
        TransferHeader(filter, result?.categories.orEmpty(), back) { model.filter.value = it }
        when {
            result == null -> Text(stringResource(R.string.loading))

            result.visible.isEmpty() -> Text(
                stringResource(
                    if (result.byName.isEmpty()) {
                        R.string.transfer_empty
                    } else {
                        R.string.transfer_no_match
                    }
                ),
                Modifier.padding(16.dp)
            )

            else -> key(result.filter) {
                TransferRows(result) {
                    focus.clearFocus()
                    model.select(it)
                }
            }
        }
    }
    draft?.let { TransferSheet(it, model::dismiss, model::submit) }
}

@Composable
private fun TransferHeader(
    filter: TransferFilter,
    categories: Map<Long, Category>,
    back: () -> Unit,
    update: (TransferFilter) -> Unit
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
        }
        Text(
            stringResource(R.string.category_transfer),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge
        )
        TypeSwitch(filter.type) { update(filter.copy(type = it, categoryId = null)) }
    }
    OutlinedTextField(
        filter.keyword,
        { update(filter.copy(keyword = it)) },
        Modifier.fillMaxWidth().padding(top = 8.dp),
        singleLine = true,
        placeholder = { Text(stringResource(R.string.transfer_search)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_action_search), null) },
        trailingIcon = {
            if (filter.keyword.isNotEmpty()) {
                IconButton(onClick = { update(filter.copy(keyword = "")) }) {
                    Icon(
                        painterResource(R.drawable.ic_action_clear_circle),
                        stringResource(R.string.transfer_clear)
                    )
                }
            }
        }
    )
    TextButton(onClick = {
        focus.clearFocus()
        choosing = true
    }) {
        Text(categories[filter.categoryId]?.name ?: stringResource(R.string.transfer_all))
        Icon(painterResource(R.drawable.ic_action_dropdown), null)
    }
    if (choosing) {
        SourceFilter(categories.values.toList(), filter.categoryId, { choosing = false }) {
            update(filter.copy(categoryId = it))
            choosing = false
        }
    }
}

@Composable
private fun SourceFilter(
    categories: List<Category>,
    selected: Long?,
    dismiss: () -> Unit,
    choose: (Long?) -> Unit
) {
    AccountBookBottomSheet(dismiss, stringResource(R.string.filter_categories)) {
        TextButton(onClick = { choose(null) }, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.transfer_all))
            if (selected == null) Icon(painterResource(R.drawable.ic_action_check), null)
        }
        CategoryGrid(Modifier.heightIn(max = 420.dp)) {
            items(categories, key = { it.id }) { category ->
                CategoryGridTile(category, category.id == selected, category.sourceLabel()) {
                    choose(category.id)
                }
            }
        }
    }
}

@Composable
private fun Category.sourceLabel() = if (isEnabled || SystemCategories.isSystemHidden(this)) {
    name
} else {
    stringResource(R.string.disabled_category, name)
}

@Composable
private fun TransferRows(list: TransferList, select: (NameGroup) -> Unit) {
    SettingsCard {
        IconList(Modifier.fillMaxWidth()) {
            items(list.visible, key = { "${it.categoryId}:${it.normalizedName}" }) { row ->
                val category = list.categories.getValue(row.categoryId)
                Row(
                    Modifier.fillMaxWidth().clickable { select(row) }.padding(14.dp, 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CategoryIcon(category, disabled = !category.isEnabled)
                    Column(Modifier.weight(1f)) {
                        Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            category.sourceLabel(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(stringResource(R.string.transfer_count, row.count))
                    Icon(
                        painterResource(R.drawable.ic_action_chevron_right),
                        null,
                        Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
