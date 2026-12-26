package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.model.ValidatedCaptureMapping
import com.asterfall.accountbook.domain.result.AppResult
import kotlinx.coroutines.flow.Flow

interface CaptureMappingRepository {
    fun observe(handle: LedgerHandle, type: TransactionType): Flow<List<CaptureMapping>>
    suspend fun save(
        handle: LedgerHandle,
        mapping: ValidatedCaptureMapping,
        expected: CaptureMapping?
    ): AppResult<Long>
    suspend fun delete(handle: LedgerHandle, expected: CaptureMapping): AppResult<Unit>
}
