package com.asterfall.accountbook.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asterfall.accountbook.BuildConfig
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.ThemeMode
import com.asterfall.accountbook.ui.component.AccountBookBottomSheet
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors

private val ThemeMode.label get() = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

internal data class CategoryLinks(val manage: () -> Unit, val transfer: () -> Unit)

internal data class CaptureLink(val enabled: Boolean, val open: () -> Unit)

@Composable
internal fun SettingsScreen(
    mode: ThemeMode,
    apply: (ThemeMode) -> Unit,
    categories: CategoryLinks,
    capture: CaptureLink,
    protection: @Composable () -> Unit
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(
            stringResource(R.string.settings),
            style = MaterialTheme.typography.headlineSmall,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )
        SectionTitle(R.string.appearance_group)
        SettingsCard {
            SettingRow(R.string.appearance, trailing = {
                Text(stringResource(mode.label), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }) { choosing = true }
            SettingDivider()
            SettingRow(R.string.categories, action = categories.manage)
            SettingDivider()
            SettingRow(R.string.category_transfer, action = categories.transfer)
            SettingDivider()
            SettingRow(R.string.auto_capture, trailing = {
                Text(
                    stringResource(
                        if (capture.enabled) R.string.capture_on else R.string.capture_off
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }, action = capture.open)
        }
        SectionTitle(R.string.protection)
        SettingsCard(protection)
        Text(
            stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (choosing) {
        AccountBookBottomSheet({ choosing = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                ThemeMode.entries.forEach { option ->
                    ThemeOption(option, option == mode) {
                        apply(option)
                        choosing = false
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeOption(option: ThemeMode, active: Boolean, choose: () -> Unit) {
    val fill = if (active) LocalAccountBookColors.current.highlight else Color.Transparent
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(fill)
            .clickable(onClick = choose).semantics { selected = active }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(option.label), Modifier.weight(1f))
        if (active) {
            Icon(
                painterResource(R.drawable.ic_action_check),
                null,
                tint = MaterialTheme.colorScheme.secondary
            )
        }
    }
}

@Composable
internal fun SectionTitle(title: Int) {
    Text(
        stringResource(title),
        Modifier.padding(top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
internal fun SettingsCard(content: @Composable () -> Unit) {
    val warm = LocalAccountBookColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = warm.card
    ) {
        Column { content() }
    }
}

@Composable
internal fun SettingDivider() {
    val divider = LocalAccountBookColors.current.divider
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = divider)
}

@Composable
internal fun SettingSwitchRow(
    label: Int,
    value: Boolean,
    enabled: Boolean = true,
    subtitle: String? = null,
    onValueChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value, enabled, role = Role.Switch, onValueChange = onValueChange)
            .padding(16.dp, 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.55f)) {
            Text(stringResource(label), fontWeight = FontWeight.Medium)
            subtitle?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Switch(checked = value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun SettingRow(
    label: Int,
    subtitle: String? = null,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {},
    action: () -> Unit
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, onClick = action).padding(16.dp, 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingIcon(label)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(label), fontWeight = FontWeight.Medium)
            subtitle?.let { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
        }
        trailing()
        Icon(painterResource(R.drawable.ic_action_chevron_right), null, Modifier.size(18.dp), muted)
    }
}

@Composable
private fun SettingIcon(label: Int) {
    val icon = when (label) {
        R.string.appearance -> R.drawable.ic_setting_appearance
        R.string.categories -> R.drawable.ic_setting_categories
        R.string.category_transfer -> R.drawable.ic_setting_transfer
        R.string.auto_capture -> R.drawable.ic_setting_capture
        R.string.backup_auto -> R.drawable.ic_setting_protection
        R.string.data_export -> R.drawable.ic_setting_export
        R.string.data_import -> R.drawable.ic_setting_import
        R.string.backup_restore -> R.drawable.ic_setting_restore
        R.string.diagnostic_logs -> R.drawable.ic_action_info
        else -> return
    }
    Icon(painterResource(icon), null, Modifier.size(21.dp), MaterialTheme.colorScheme.onSurface)
}
