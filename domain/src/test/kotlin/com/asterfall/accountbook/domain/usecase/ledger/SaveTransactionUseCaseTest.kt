package com.asterfall.accountbook.domain.usecase.ledger

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveTransactionUseCaseTest {
    private val calendar = LedgerCalendar(
        Clock.fixed(Instant.parse("2026-12-31T16:00:00Z"), ZoneOffset.UTC)
    )
    private val handle = object : LedgerHandle {
        override val invalidation = emptyFlow<AppError>()
    }
    private val entries = mutableListOf<NewTransaction>()
    private val save = SaveTransactionUseCase(
        object : TransactionRepository {
            override suspend fun add(handle: LedgerHandle, entry: NewTransaction): AppResult<Long> {
                entries.add(entry)
                return AppResult.Success(1)
            }

            override fun pages(
                handle: LedgerHandle,
                range: MonthRange
            ): Flow<PagingData<Transaction>> = emptyFlow()

            override fun names(handle: LedgerHandle, categoryId: Long) = emptyFlow<List<String>>()
        },
        calendar
    )
    private val valid =
        EntryDraft(calendar.today(), categoryId = 1, amount = "1000.20", name = " 　🍜 ")

    @Test
    fun rejectsInvalidFieldsBeforeCallingRepository() = runBlocking {
        val cases = listOf(
            valid.copy(amount = ".001") to AppError.INVALID_AMOUNT,
            valid.copy(categoryId = null) to AppError.INVALID_CATEGORY,
            valid.copy(name = "　") to AppError.EMPTY_NAME,
            valid.copy(date = calendar.today().plusDays(1)) to AppError.INVALID_DATE
        )
        for ((draft, error) in cases) assertEquals(AppResult.Failure(error), save(handle, draft))
        assertEquals(0, entries.size)
    }

    @Test
    fun preservesOriginalNameAndExactFen() = runBlocking {
        assertEquals(AppResult.Success(1L), save(handle, valid))
        assertEquals(valid.name, entries.single().name)
        assertEquals(100020L, entries.single().amount.fen)
        assertEquals("2027-01-01", entries.single().date.toString())
    }
}
