package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.ThemeMode

private val ThemeMode.label get() = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(mode: ThemeMode, apply: (ThemeMode) -> Unit, categories: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall)
        SectionTitle(R.string.appearance_group)
        Setting(R.string.appearance, mode.label) { choosing = true }
        Setting(R.string.categories, action = categories)
        SectionTitle(R.string.protection)
        Setting(R.string.backup_auto, R.string.later_backup)
        Setting(R.string.backup_export, R.string.later_backup)
        Setting(R.string.backup_import, R.string.later_backup)
        Setting(R.string.backup_restore, R.string.later_backup)
    }
    if (choosing) {
        ModalBottomSheet(onDismissRequest = { choosing = false }) {
            ThemeMode.entries.forEach { option ->
                val active = option == mode
                val check = if (active) stringResource(R.string.selected_symbol) else ""
                Text(
                    stringResource(option.label) + check,
                    Modifier.fillMaxWidth().clickable {
                        apply(option)
                        choosing = false
                    }.semantics { selected = active }.padding(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun SectionTitle(title: Int) {
    Text(
        stringResource(title),
        Modifier.padding(top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun Setting(label: Int, value: Int? = null, action: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = action != null) { action?.invoke() }
            .padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        if (value != null) {
            Text(stringResource(value), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
