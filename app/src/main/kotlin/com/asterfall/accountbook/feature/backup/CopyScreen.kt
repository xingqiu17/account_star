package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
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
    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = back) {
            Text(stringResource(R.string.back), color = MaterialTheme.colorScheme.onSurface)
        }
        Text(stringResource(R.string.backup_auto), style = MaterialTheme.typography.headlineSmall)
        CopyLabel(status)
        status.directoryName?.let { Text(stringResource(R.string.copy_directory, it)) }
        status.latestFileName?.let { Text(stringResource(R.string.copy_latest, it)) }
        status.previousFileName?.let { Text(stringResource(R.string.copy_previous, it)) }
        Text(stringResource(R.string.copy_explain))
        Text(stringResource(R.string.backup_risk), color = MaterialTheme.colorScheme.error)
        if (status.failed) {
            status.lastError?.let { Text(stringResource(it.messageId())) }
            Button(onClick = model::retry) { Text(stringResource(R.string.copy_retry)) }
        }
        Button(onClick = { picker.launch(null) }) {
            Text(stringResource(if (enabled) R.string.copy_reselect else R.string.copy_choose))
        }
        if (enabled) {
            TextButton(onClick = { disabling = true }) {
                Text(stringResource(R.string.copy_disable), color = MaterialTheme.colorScheme.error)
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
    val color = when {
        status.failed -> MaterialTheme.colorScheme.error
        status.state == CopyState.CURRENT -> LocalAccountBookColors.current.income
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(stringResource(label), color = color)
    LastSuccess(status)
}

@Composable
private fun LastSuccess(status: CopyStatus) {
    val time = status.lastSuccessAtMillis
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    if (time != null) {
        val text = Instant.ofEpochMilli(time).displayTime()
        Text(stringResource(R.string.copy_last_success, text), color = ink)
    } else if (status.failed) {
        Text(stringResource(R.string.copy_first_failure), color = ink)
    }
}

@Composable
internal fun CopyWarning(model: ProtectionViewModel) {
    val status by model.status.collectAsStateWithLifecycle()
    if (status.failed) {
        ElevatedCard(Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.copy_failed), color = MaterialTheme.colorScheme.error)
                LastSuccess(status)
                Button(onClick = model::retry) { Text(stringResource(R.string.copy_retry)) }
            }
        }
    }
}
