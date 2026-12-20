package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.settings.SettingDivider
import com.asterfall.accountbook.feature.settings.SettingRow
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val beijing = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    .withZone(ZoneOffset.ofHours(8))

internal fun Instant.displayTime(): String = beijing.format(this)

@Composable
internal fun ProtectionSettings(model: ProtectionViewModel, copies: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    var exporting by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        it?.let { model.export(it.toString()) }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) {
        it?.let { model.preview(it.toString()) }
    }
    LaunchedEffect(model) { model.inspect() }
    val ready = !state.busy
    SettingRow(R.string.backup_auto, lastSuccess(status), ready, { CopyLabel(status) }, copies)
    SettingDivider()
    SettingRow(R.string.backup_export, enabled = ready && state.info != null) { exporting = true }
    SettingDivider()
    SettingRow(R.string.backup_import, enabled = ready) { open.launch(arrayOf("*/*")) }
    SettingDivider()
    SettingRow(
        R.string.backup_restore,
        recoverySubtitle(state),
        enabled = ready && state.info?.recovery != null
    ) { model.preview(null) }
    SettingDivider()
    DiagnosticSetting()
    if (exporting) {
        state.info?.let { info ->
            ConfirmExport(info.counts, { exporting = false }) {
                exporting = false
                create.launch(model.manualName())
            }
        }
    }
    ProtectionFeedback(model, state)
}

@Composable
private fun recoverySubtitle(state: ProtectionState): String {
    val info = state.info
    val recovery = info?.recovery
    return when {
        recovery != null -> stringResource(
            R.string.recovery_summary,
            recovery.exportedAt.displayTime(),
            recovery.counts.income + recovery.counts.expense
        )

        state.busy -> stringResource(R.string.loading)

        info == null -> stringResource(R.string.read_error)

        info.recoveryError == AppError.RECOVERY_MISSING -> stringResource(R.string.recovery_missing)

        else -> stringResource(R.string.recovery_invalid)
    }
}

@Composable
private fun Counts(counts: BookCounts) {
    Text(stringResource(R.string.backup_counts, counts.income, counts.expense, counts.categories))
}

@Composable
internal fun BackupSummary(info: BackupInfo) {
    Text(stringResource(R.string.backup_time, info.exportedAt.displayTime()))
    Counts(info.counts)
}

@Composable
private fun ConfirmExport(counts: BookCounts, cancel: () -> Unit, choose: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(R.string.backup_export)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.backup_scope))
                Counts(counts)
                Text(stringResource(R.string.backup_risk), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(onClick = choose) { Text(stringResource(R.string.backup_choose)) }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun ProtectionFeedback(model: ProtectionViewModel, state: ProtectionState) {
    val preview = state.preview
    val error = state.error
    val exported = state.exported
    when {
        state.busy -> AlertDialog(
            onDismissRequest = {},
            text = { Text(stringResource(R.string.loading)) },
            confirmButton = {}
        )

        preview != null -> ConfirmImport(preview, state.restoring, model)

        error != null || exported != null -> AlertDialog(
            onDismissRequest = model::dismiss,
            text = {
                if (error != null) {
                    Text(stringResource(error.messageId()))
                } else {
                    Text(stringResource(R.string.backup_exported, exported.orEmpty()))
                }
            },
            confirmButton = {
                Button(onClick = model::dismiss) { Text(stringResource(R.string.confirm)) }
            }
        )
    }
}

internal fun AppError.messageId() = when (this) {
    AppError.LEDGER_CHANGED -> R.string.backup_changed
    AppError.BACKUP_LIMIT -> R.string.backup_limit
    AppError.INVALID_BACKUP -> R.string.backup_invalid
    AppError.RECOVERY_MISSING -> R.string.recovery_missing
    AppError.RECOVERY_FAILED -> R.string.recovery_failed
    AppError.DIRECTORY_UNAVAILABLE -> R.string.copy_access
    AppError.NO_SPACE -> R.string.no_space
    AppError.REVISION_LIMIT -> R.string.fault_limit
    else -> R.string.backup_failed
}

@Composable
private fun ConfirmImport(preview: BackupPreview, restoring: Boolean, model: ProtectionViewModel) {
    val label = if (restoring) R.string.backup_restore else R.string.backup_import
    AlertDialog(
        onDismissRequest = model::dismiss,
        title = { Text(stringResource(label)) },
        text = {
            val info = preview.source
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.backup_time, info.exportedAt.displayTime()))
                Text(stringResource(R.string.backup_revision, info.sourceRevision))
                Row(
                    Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.backup_before))
                        Counts(preview.current)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.backup_after))
                        Counts(info.counts)
                    }
                }
                Text(stringResource(R.string.backup_warning))
            }
        },
        confirmButton = {
            Button(
                onClick = model::confirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) { Text(stringResource(R.string.backup_replace)) }
        },
        dismissButton = {
            TextButton(onClick = model::dismiss) { Text(stringResource(R.string.backup_keep)) }
        }
    )
}
