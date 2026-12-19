package com.asterfall.accountbook.domain.usecase.ledger

import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate

sealed interface EntryMode {
    data object Create : EntryMode
    data class Edit(val id: Long) : EntryMode
}

class DeleteTransactionUseCase(private val repository: TransactionRepository) {
    suspend operator fun invoke(handle: LedgerHandle, id: Long) = repository.delete(handle, id)
}

data class EntryDraft(
    val date: LocalDate,
    val type: TransactionType = TransactionType.EXPENSE,
    val amount: String = "",
    val name: String = "",
    val categoryId: Long? = null
)

class SaveTransactionUseCase(
    private val repository: TransactionRepository,
    private val calendar: LedgerCalendar
) {
    suspend operator fun invoke(
        handle: LedgerHandle,
        draft: EntryDraft,
        mode: EntryMode = EntryMode.Create,
        expectedUpdatedAt: Long? = null
    ): AppResult<Long> {
        val amount = AmountRules.parse(draft.amount)
        val name = NameRules.entry(draft.name)
        val id = draft.categoryId
        return when {
            amount is AppResult.Failure -> amount

            id == null || id <= 0 -> AppResult.Failure(AppError.INVALID_CATEGORY)

            name is AppResult.Failure -> name

            !calendar.canRecord(draft.date) -> AppResult.Failure(AppError.INVALID_DATE)

            mode is EntryMode.Edit -> repository.update(
                handle,
                UpdateTransaction(
                    mode.id,
                    requireNotNull(expectedUpdatedAt),
                    (amount as AppResult.Success).data,
                    id,
                    draft.type,
                    draft.name,
                    draft.date
                )
            )

            else -> repository.add(
                handle,
                NewTransaction(
                    (amount as AppResult.Success).data,
                    id,
                    draft.type,
                    draft.name,
                    draft.date
                )
            )
        }
    }
}
