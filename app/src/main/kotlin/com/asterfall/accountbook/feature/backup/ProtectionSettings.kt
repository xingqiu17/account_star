package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.settings.SettingDivider
import com.asterfall.accountbook.feature.settings.SettingRow
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.AccountBookLoadingDialog
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.DialogInfoCard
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
    var entering by remember(model) { mutableStateOf(true) }
    LaunchedEffect(model) {
        model.inspect()
        entering = false
    }
    val ready = !state.busy
    SettingRow(R.string.backup_auto, lastSuccess(status), ready, { CopyLabel(status) }, copies)
    SettingDivider()
    BackupRows(model, state)
    SettingDivider()
    SettingRow(
        R.string.backup_restore,
        recoverySubtitle(if (entering) state.copy(inspecting = true) else state),
        enabled = ready && state.info?.recovery != null
    ) { model.preview(null) }
    SettingDivider()
    DiagnosticSetting()
}

@Composable
private fun BackupRows(model: ProtectionViewModel, state: ProtectionState) {
    var sheet by rememberSaveable { mutableStateOf<TransferDirection?>(null) }
    var export by rememberSaveable { mutableStateOf<TransferFormat?>(null) }
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) {
        it?.let { model.export(it.toString()) }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) {
        it?.let { model.preview(it.toString()) }
    }
    val createExcel = rememberLauncherForActivityResult(CreateDocument(XLSX_MIME)) {
        it?.let { model.exportExcel(it.toString()) }
    }
    val openSheet = rememberLauncherForActivityResult(OpenDocument()) {
        it?.let { model.previewSpreadsheet(it.toString()) }
    }
    SettingRow(
        R.string.data_export,
        stringResource(R.string.data_export_hint),
        enabled = !state.busy && state.info != null
    ) { sheet = TransferDirection.EXPORT }
    SettingDivider()
    SettingRow(
        R.string.data_import,
        stringResource(R.string.data_import_hint),
        enabled = !state.busy
    ) { sheet = TransferDirection.IMPORT }
    sheet?.let { direction ->
        TransferSheet(direction, { sheet = null }) { format ->
            sheet = null
            if (direction == TransferDirection.EXPORT) {
                export = format
            } else {
                val picker = if (format == TransferFormat.BACKUP) open else openSheet
                picker.launch(arrayOf("*/*"))
            }
        }
    }
    val counts = state.info?.counts ?: return
    val dismiss = { export = null }
    when (export) {
        TransferFormat.BACKUP -> ExportDialog(R.string.backup_export, dismiss, {
            dismiss()
            create.launch(model.manualName())
        }) {
            Text(stringResource(R.string.backup_scope))
            Counts(counts)
        }

        TransferFormat.TABLE -> ConfirmExcelExport(counts, dismiss) {
            dismiss()
            createExcel.launch(model.excelName())
        }

        null -> Unit
    }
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

        info == null && state.inspecting -> stringResource(R.string.backup_reading)

        info == null -> stringResource(R.string.read_error)

        info.recoveryError == AppError.RECOVERY_MISSING -> stringResource(R.string.recovery_missing)

        else -> stringResource(R.string.recovery_invalid)
    }
}

@Composable
private fun Counts(counts: BookCounts) {
    Text(stringResource(R.string.backup_counts, counts.income, counts.expense, counts.categories))
    Text(stringResource(R.string.backup_icons, counts.customIcons))
    if (counts.mappings > 0) Text(stringResource(R.string.backup_mappings, counts.mappings))
}

@Composable
internal fun BackupSummary(info: BackupInfo) {
    Text(stringResource(R.string.backup_time, info.exportedAt.displayTime()))
    Counts(info.counts)
}

@Composable
internal fun ProtectionDialogs(model: ProtectionViewModel, state: ProtectionState) {
    when {
        state.busy -> AccountBookLoadingDialog(stringResource(R.string.loading))

        state.preview != null -> ConfirmImport(state.preview, state.restoring, model)

        state.spreadsheetPreview != null -> ConfirmSpreadsheetImport(
            state.spreadsheetPreview,
            state.skipDuplicates,
            model
        )

        else -> feedbackMessage(state)?.let { message ->
            AccountBookDialog(
                dismiss = model::dismiss,
                confirm = DialogAction(R.string.confirm, click = model::dismiss),
                cancelLabel = null
            ) { Text(message) }
        }
    }
}

@Composable
private fun feedbackMessage(state: ProtectionState): String? = when {
    state.error != null -> stringResource(state.error.messageId())

    state.exported != null -> stringResource(R.string.backup_exported, state.exported)

    state.exportedExcel != null -> stringResource(R.string.excel_exported, state.exportedExcel)

    state.imported != null -> stringResource(
        R.string.spreadsheet_imported,
        state.imported.incomeCount,
        state.imported.expenseCount
    )

    else -> null
}

internal fun AppError.messageId() = when (this) {
    AppError.LEDGER_CHANGED -> R.string.backup_changed
    AppError.BACKUP_LIMIT -> R.string.backup_limit
    AppError.INVALID_BACKUP -> R.string.backup_invalid
    AppError.INVALID_SPREADSHEET -> R.string.spreadsheet_invalid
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
    AccountBookDialog(
        dismiss = model::dismiss,
        title = stringResource(label),
        confirm = DialogAction(R.string.backup_replace, dangerous = true, click = model::confirm),
        cancelLabel = R.string.backup_keep
    ) {
        val info = preview.source
        Text(stringResource(R.string.backup_time, info.exportedAt.displayTime()))
        Text(stringResource(R.string.backup_revision, info.sourceRevision))
        DialogInfoCard {
            Text(stringResource(R.string.backup_before))
            Counts(preview.current)
            Text(stringResource(R.string.backup_after))
            Counts(info.counts)
        }
        Text(stringResource(R.string.backup_warning))
    }
}
