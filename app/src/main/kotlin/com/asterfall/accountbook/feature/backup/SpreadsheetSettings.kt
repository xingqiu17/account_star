package com.asterfall.accountbook.feature.backup

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.repository.SpreadsheetPreview
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.feature.settings.SettingSwitchRow
import com.asterfall.accountbook.ui.component.AccountBookDialog
import com.asterfall.accountbook.ui.component.DialogAction
import com.asterfall.accountbook.ui.component.DialogInfoCard

internal const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

@Composable
internal fun ConfirmExcelExport(counts: BookCounts, cancel: () -> Unit, choose: () -> Unit) {
    ExportDialog(R.string.excel_export, cancel, choose) {
        Text(stringResource(R.string.excel_counts, counts.income, counts.expense))
    }
}

@Composable
internal fun ConfirmSpreadsheetImport(
    preview: SpreadsheetPreview,
    skipDuplicates: Boolean,
    model: ProtectionViewModel
) {
    val summary = preview.summary(skipDuplicates)
    AccountBookDialog(
        dismiss = model::dismiss,
        title = stringResource(R.string.spreadsheet_import),
        confirm = DialogAction(
            R.string.spreadsheet_append,
            enabled = summary.validCount > 0,
            click = model::confirmSpreadsheet
        )
    ) {
        Text(stringResource(R.string.spreadsheet_file, preview.fileName))
        SettingSwitchRow(
            R.string.sheet_skip,
            skipDuplicates,
            preview.canImportFull,
            stringResource(R.string.sheet_skip_hint),
            model::setSkipDuplicates
        )
        if (!preview.canImportFull) Text(stringResource(R.string.sheet_capacity))
        val duplicates = if (skipDuplicates) preview.duplicateCount else 0L
        Text(stringResource(R.string.sheet_duplicates, duplicates))
        val income = AmountRules.display(summary.incomeTotalFen)
        val expense = AmountRules.display(summary.expenseTotalFen)
        DialogInfoCard {
            Text(stringResource(R.string.spreadsheet_income, summary.incomeCount, income))
            Text(stringResource(R.string.spreadsheet_expense, summary.expenseCount, expense))
        }
        val undefined = summary.undefinedIncomeCount + summary.undefinedExpenseCount
        if (undefined > 0) Text(stringResource(R.string.spreadsheet_undefined, undefined))
        if (preview.skippedCount > 0) {
            Text(stringResource(R.string.spreadsheet_skipped, preview.skippedCount))
            preview.sampleIssues.take(5).forEach { issue ->
                val reason = stringResource(issue.reason.messageId())
                Text(stringResource(R.string.spreadsheet_issue, issue.rowNumber, reason))
            }
        }
        Text(stringResource(R.string.sheet_append_hint))
        if (summary.validCount == 0L) Text(stringResource(R.string.spreadsheet_empty))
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
