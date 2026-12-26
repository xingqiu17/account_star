package com.asterfall.accountbook.domain.usecase.ledger

import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.repository.CaptureMappingRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules

class SaveCaptureMappingUseCase(private val repository: CaptureMappingRepository) {
    suspend operator fun invoke(
        handle: LedgerHandle,
        draft: CaptureMappingDraft,
        expected: CaptureMapping?
    ): AppResult<Long> = when (val result = CaptureMappingRules.validate(draft)) {
        is AppResult.Failure -> result
        is AppResult.Success -> repository.save(handle, result.data, expected)
    }
}

class DeleteCaptureMappingUseCase(private val repository: CaptureMappingRepository) {
    suspend operator fun invoke(handle: LedgerHandle, expected: CaptureMapping) =
        repository.delete(handle, expected)
}
