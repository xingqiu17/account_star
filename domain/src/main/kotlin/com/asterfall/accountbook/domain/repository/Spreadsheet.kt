package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.result.AppResult

enum class SpreadsheetIssueReason {
    NEUTRAL,
    CLOSED,
    INVALID_TYPE,
    INVALID_DATE,
    INVALID_AMOUNT,
    EMPTY_NAME,
    NAME_TOO_LONG,
    INVALID_NAME_CHARACTER
}

data class SpreadsheetRowIssue(val rowNumber: Int, val reason: SpreadsheetIssueReason)

data class SpreadsheetPreview(
    val token: String,
    val fileName: String,
    val ledgerId: String,
    val revision: Long,
    val incomeCount: Long,
    val expenseCount: Long,
    val incomeTotalFen: Long,
    val expenseTotalFen: Long,
    val undefinedIncomeCount: Long,
    val undefinedExpenseCount: Long,
    val willCreateUndefinedIncome: Boolean,
    val willCreateUndefinedExpense: Boolean,
    val skippedCount: Long,
    val sampleIssues: List<SpreadsheetRowIssue>
) {
    val validCount get() = incomeCount + expenseCount
}

data class SpreadsheetImportOutcome(val incomeCount: Long, val expenseCount: Long)

interface SpreadsheetRepository {
    suspend fun exportXlsx(handle: LedgerHandle, uri: String): AppResult<String>
    suspend fun previewImport(handle: LedgerHandle, uri: String): AppResult<SpreadsheetPreview>
    suspend fun appendImport(
        handle: LedgerHandle,
        preview: SpreadsheetPreview
    ): AppResult<SpreadsheetImportOutcome>
    suspend fun discard(preview: SpreadsheetPreview)
}
