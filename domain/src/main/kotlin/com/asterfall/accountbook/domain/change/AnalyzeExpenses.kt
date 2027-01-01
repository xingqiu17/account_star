package com.asterfall.accountbook.domain.change

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import kotlinx.coroutines.flow.Flow

data class AnalysisRequest(
    val window: ChangeWindow,
    val excluded: Set<Long> = emptySet(),
    val draft: Set<Long> = emptySet()
)

data class EvidenceFilter(
    val spans: List<ExpenseSpan>,
    val revision: Long,
    val evidence: Evidence? = null,
    val excluded: Set<Long> = emptySet()
)

interface ChangeRepository {
    fun revisions(handle: LedgerHandle): Flow<Long>
    suspend fun read(handle: LedgerHandle, request: AnalysisRequest): ChangeSnapshot
    fun pages(handle: LedgerHandle, filter: EvidenceFilter): Flow<PagingData<Transaction>>
}

class AnalyzeExpenses(private val repository: ChangeRepository) {
    fun revisions(handle: LedgerHandle) = repository.revisions(handle)
    suspend operator fun invoke(handle: LedgerHandle, request: AnalysisRequest): ChangeReport {
        val snapshot = repository.read(handle, request)
        val valid = snapshot.selected.filterKeys { it in request.excluded }
        return ChangeReport(request.window, snapshot, valid)
    }

    fun pages(handle: LedgerHandle, filter: EvidenceFilter) = repository.pages(handle, filter)
}
