package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
import com.asterfall.accountbook.feature.settings.SettingsCard
import com.asterfall.accountbook.ui.theme.LocalAccountBookColors
import java.time.Instant

@Composable
internal fun CopyScreen(model: ProtectionViewModel, back: () -> Unit) {
    val status by model.status.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        uri?.let { model.configure(it.toString()) }
    }
    var disabling by rememberSaveable { mutableStateOf(false) }
    val enabled = status.directoryUri != null
    Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(painterResource(R.drawable.ic_action_back), stringResource(R.string.back))
            }
            Text(stringResource(R.string.backup_auto), style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CopyCards(status)
            if (status.failed) {
                status.lastError?.let { Text(stringResource(it.messageId())) }
                Button(onClick = model::retry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.copy_retry))
                }
            }
            Button(onClick = { picker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (enabled) R.string.copy_reselect else R.string.copy_choose))
            }
            if (enabled) {
                TextButton(onClick = { disabling = true }, modifier = Modifier.fillMaxWidth()) {
                    val danger = MaterialTheme.colorScheme.error
                    Text(stringResource(R.string.copy_disable), color = danger)
                }
            }
        }
    }
    if (disabling) {
        ConfirmDisable({ disabling = false }) {
            disabling = false
            model.configure(null)
        }
    }
    ProtectionFeedback(model, state)
}

@Composable
private fun CopyCards(status: CopyStatus) {
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CopyLabel(status)
            lastSuccess(status)?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            status.directoryName?.let { Text(stringResource(R.string.copy_directory, it)) }
            status.latestFileName?.let { Text(stringResource(R.string.copy_latest, it)) }
            status.previousFileName?.let { Text(stringResource(R.string.copy_previous, it)) }
        }
    }
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.copy_explain))
            Text(stringResource(R.string.backup_risk), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ConfirmDisable(cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        text = { Text(stringResource(R.string.copy_disable_warning)) },
        confirmButton = {
            TextButton(onClick = confirm) {
                Text(stringResource(R.string.copy_disable), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun CopyLabel(status: CopyStatus) {
    val label = when (status.state) {
        CopyState.DISABLED -> R.string.copy_disabled
        CopyState.PENDING -> R.string.copy_pending
        CopyState.WRITING -> R.string.copy_writing
        CopyState.CURRENT -> R.string.copy_current
        CopyState.RETRY, CopyState.BLOCKED -> R.string.copy_error
    }
    val colors = MaterialTheme.colorScheme
    val warm = LocalAccountBookColors.current
    val (fill, ink) = when {
        status.failed -> colors.errorContainer to colors.onErrorContainer
        status.state == CopyState.CURRENT -> warm.incomeBackground to warm.income
        else -> warm.mutedSurface to colors.onSurfaceVariant
    }
    Text(
        stringResource(label),
        Modifier.background(fill, CircleShape).padding(10.dp, 5.dp),
        color = ink,
        style = MaterialTheme.typography.labelMedium
    )
}

@Composable
internal fun lastSuccess(status: CopyStatus): String? {
    val time = status.lastSuccessAtMillis?.let { Instant.ofEpochMilli(it).displayTime() }
    return when {
        time != null -> stringResource(R.string.copy_last_success, time)
        status.failed -> stringResource(R.string.copy_first_failure)
        else -> null
    }
}

@Composable
internal fun CopyWarning(model: ProtectionViewModel) {
    val status by model.status.collectAsStateWithLifecycle()
    if (status.failed) {
        ElevatedCard(Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.copy_failed), color = MaterialTheme.colorScheme.error)
                lastSuccess(status)?.let { Text(it) }
                Button(onClick = model::retry) { Text(stringResource(R.string.copy_retry)) }
            }
        }
    }
}
