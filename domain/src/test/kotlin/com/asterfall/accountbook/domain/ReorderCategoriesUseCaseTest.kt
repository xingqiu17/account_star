package com.asterfall.accountbook.domain

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.usecase.ledger.ReorderCategoriesUseCase
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderCategoriesUseCaseTest {
    @Test
    fun rejectsEmptyAndRepeatedIdsBeforeDelegating() = runBlocking {
        val handle = object : LedgerHandle {
            override val invalidation = emptyFlow<AppError>()
        }
        val calls = mutableListOf<List<Long>>()
        val repository = object : CategoryRepository {
            override fun enabled(handle: LedgerHandle) = error("unexpected")
            override fun observeAll(handle: LedgerHandle) = error("unexpected")
            override fun nameGroups(handle: LedgerHandle, type: TransactionType) = error("unused")
            override suspend fun transfer(handle: LedgerHandle, request: NameTransfer) =
                error("unused")
            override suspend fun removeCategory(
                handle: LedgerHandle,
                source: Category,
                expectedCount: Int,
                targetId: Long?
            ) = error("unused")
            override suspend fun usage(handle: LedgerHandle, categoryId: Long) = error("unexpected")
            override fun observeAllWithCount(handle: LedgerHandle) = error("unexpected")
            override suspend fun create(
                handle: LedgerHandle,
                type: TransactionType,
                name: String,
                iconKey: String,
                iconDisplayMode: IconDisplayMode
            ) = error("unexpected")
            override suspend fun update(
                handle: LedgerHandle,
                id: Long,
                name: String,
                iconKey: String,
                iconDisplayMode: IconDisplayMode
            ) = error("unexpected")
            override suspend fun rename(handle: LedgerHandle, id: Long, name: String) =
                error("unexpected")
            override suspend fun setEnabled(handle: LedgerHandle, id: Long, enabled: Boolean) =
                error("unexpected")
            override suspend fun reorder(
                handle: LedgerHandle,
                type: TransactionType,
                orderedIds: List<Long>
            ): AppResult<Unit> {
                calls.add(orderedIds)
                return AppResult.Success(Unit)
            }
        }
        val reorder = ReorderCategoriesUseCase(repository)
        val type = TransactionType.EXPENSE
        val invalid = AppResult.Failure(AppError.INVALID_CATEGORY)
        assertEquals(invalid, reorder(handle, type, emptyList()))
        assertEquals(invalid, reorder(handle, type, listOf(1L, 1L)))
        assertEquals(AppResult.Success(Unit), reorder(handle, type, listOf(2L, 1L)))
        assertEquals(listOf(listOf(2L, 1L)), calls)
    }
}
