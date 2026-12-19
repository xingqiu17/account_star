package com.asterfall.accountbook.domain.usecase.ledger

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.NameRules

class SaveCategoryUseCase(private val repository: CategoryRepository) {
    suspend operator fun invoke(
        handle: LedgerHandle,
        type: TransactionType,
        name: String,
        iconKey: String,
        id: Long? = null
    ): CategorySaveResult {
        val valid = NameRules.category(name)
        return when {
            valid is AppResult.Failure -> CategorySaveResult.Failed(valid.error)
            id != null -> repository.rename(handle, id, name)
            iconKey !in CategoryIconKeys.all -> CategorySaveResult.Failed(AppError.INVALID_ICON)
            else -> repository.create(handle, type, name, iconKey)
        }
    }
}

class SetCategoryEnabledUseCase(private val repository: CategoryRepository) {
    suspend operator fun invoke(handle: LedgerHandle, id: Long, enabled: Boolean) =
        repository.setEnabled(handle, id, enabled)
}
