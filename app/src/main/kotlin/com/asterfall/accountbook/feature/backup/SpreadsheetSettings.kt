package com.asterfall.accountbook.feature.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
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
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.settings.SettingDivider
import com.asterfall.accountbook.feature.settings.SettingRow

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

@Composable
internal fun SpreadsheetRows(model: ProtectionViewModel, state: ProtectionState) {
    var exporting by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(CreateDocument(XLSX_MIME)) {
        it?.let { model.exportExcel(it.toString()) }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) {
        it?.let { model.previewSpreadsheet(it.toString()) }
    }
    SettingRow(
        R.string.excel_export,
        stringResource(R.string.excel_export_hint),
        enabled = !state.busy && state.info != null
    ) { exporting = true }
    SettingDivider()
    SettingRow(
        R.string.spreadsheet_import,
        stringResource(R.string.spreadsheet_import_hint),
        enabled = !state.busy
    ) { open.launch(arrayOf("*/*")) }
    if (exporting && state.info != null) {
        ConfirmExcelExport(state.info.counts, { exporting = false }) {
            exporting = false
            create.launch(model.excelName())
        }
    }
}

@Composable
private fun ConfirmExcelExport(counts: BookCounts, cancel: () -> Unit, choose: () -> Unit) {
    ExportDialog(R.string.excel_export, cancel, choose) {
        Text(stringResource(R.string.excel_counts, counts.income, counts.expense))
    }
}

@Composable
internal fun ConfirmSpreadsheetImport(preview: SpreadsheetPreview, model: ProtectionViewModel) {
    ProtectionDialog(model::dismiss) {
        Text(
            stringResource(R.string.spreadsheet_import),
            style = MaterialTheme.typography.headlineSmall
        )
        Text(stringResource(R.string.spreadsheet_file, preview.fileName))
        val income = AmountRules.display(preview.incomeTotalFen)
        val expense = AmountRules.display(preview.expenseTotalFen)
        Text(stringResource(R.string.spreadsheet_income, preview.incomeCount, income))
        Text(stringResource(R.string.spreadsheet_expense, preview.expenseCount, expense))
        val undefined = preview.undefinedIncomeCount + preview.undefinedExpenseCount
        if (undefined > 0) Text(stringResource(R.string.spreadsheet_undefined, undefined))
        if (preview.skippedCount > 0) {
            Text(stringResource(R.string.spreadsheet_skipped, preview.skippedCount))
            preview.sampleIssues.take(5).forEach { issue ->
                val reason = stringResource(issue.reason.messageId())
                Text(stringResource(R.string.spreadsheet_issue, issue.rowNumber, reason))
            }
        }
        Text(stringResource(R.string.spreadsheet_warning))
        if (preview.validCount == 0L) Text(stringResource(R.string.spreadsheet_empty))
        Button(
            onClick = model::confirmSpreadsheet,
            enabled = preview.validCount > 0,
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text(stringResource(R.string.spreadsheet_append)) }
        TextButton(onClick = model::dismiss) { Text(stringResource(R.string.cancel)) }
    }
}

internal fun SpreadsheetIssueReason.messageId() = when (this) {
    SpreadsheetIssueReason.NEUTRAL -> R.string.spreadsheet_neutral
    SpreadsheetIssueReason.CLOSED -> R.string.spreadsheet_closed
    SpreadsheetIssueReason.INVALID_TYPE -> R.string.spreadsheet_type
    SpreadsheetIssueReason.INVALID_DATE -> R.string.spreadsheet_date
    SpreadsheetIssueReason.INVALID_AMOUNT -> R.string.spreadsheet_amount
    SpreadsheetIssueReason.EMPTY_NAME -> R.string.spreadsheet_empty_name
    SpreadsheetIssueReason.NAME_TOO_LONG -> R.string.spreadsheet_long_name
    SpreadsheetIssueReason.INVALID_NAME_CHARACTER -> R.string.spreadsheet_character
}
