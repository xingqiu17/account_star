package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R

@Composable
internal fun FaultActions(reopen: () -> Unit, model: RecoveryViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        uri?.let { model.preview(it.toString()) }
    }
    val ready = state == RecoveryState.Idle
    Button(onClick = reopen, enabled = ready) { Text(stringResource(R.string.reopen)) }
    TextButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = ready) {
        Text(stringResource(R.string.fault_recover))
    }
    when (val current = state) {
        is RecoveryState.Confirm -> ConfirmRecovery(current, model)

        is RecoveryState.Failed -> {
            val reason = current.error.messageId()
            Text(stringResource(if (current.installing) R.string.fault_failed else reason))
            TextButton(onClick = model::dismiss) { Text(stringResource(R.string.confirm)) }
        }

        RecoveryState.Reopen -> LaunchedEffect(model) {
            model.dismiss()
            reopen()
        }

        RecoveryState.Busy -> Text(stringResource(R.string.loading))

        RecoveryState.Idle -> Unit
    }
    DiagnosticActions(model)
}

@Composable
private fun ConfirmRecovery(current: RecoveryState.Confirm, model: RecoveryViewModel) {
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text(stringResource(R.string.fault_recover)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BackupSummary(current.preview.source)
                Text(stringResource(R.string.fault_risk))
            }
        },
        confirmButton = {
            Button(onClick = model::confirm) { Text(stringResource(R.string.fault_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = model::dismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
internal fun DiagnosticActions(model: RecoveryViewModel = hiltViewModel()) {
    val details by model.details.collectAsStateWithLifecycle()
    val exported by model.exported.collectAsStateWithLifecycle()
    val save = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        uri?.let { model.export(it.toString()) }
    }
    TextButton(onClick = model::inspect) { Text(stringResource(R.string.diagnostic_view)) }
    TextButton(onClick = { save.launch("diagnostics.txt") }) {
        Text(stringResource(R.string.diagnostic_export))
    }
    exported?.let {
        Text(stringResource(if (it) R.string.diagnostic_success else R.string.diagnostic_failed))
    }
    details?.let { text ->
        val close = { model.details.value = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.diagnostic_view)) },
            text = {
                val empty = stringResource(R.string.diagnostic_empty)
                Text(text.ifBlank { empty }, Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = close) { Text(stringResource(R.string.confirm)) }
            }
        )
    }
}
