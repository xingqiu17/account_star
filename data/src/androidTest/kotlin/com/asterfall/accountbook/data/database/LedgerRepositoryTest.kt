package com.asterfall.accountbook.data.database

import androidx.paging.PagingSource
import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LedgerRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)
    private val date = LocalDate.of(2026, 12, 1)
    private val range = MonthRange(YearMonth.from(date))
    private val entry = NewTransaction(Money(100), 1, TransactionType.EXPENSE, "测试", date)

    private fun fixture(
        block: suspend (RoomLedgerRepository, LedgerSessionManager, LedgerHandle) -> Unit
    ) = runBlocking {
        val store = ActiveLedgerStore(
            File(temp.root, "db/ledger.db"),
            File(temp.root, "files"),
            File(temp.root, "local")
        )
        val manager = LedgerSessionManager(context, store)
        val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
        val repo = RoomLedgerRepository(manager, LedgerCalendar(clock))
        try {
            block(repo, manager, (repo.open() as AppResult.Success).data)
        } finally {
            manager.close()
        }
    }

    @Test
    fun fullDayDoesNotDependOnFirstPageAndReopenKeepsBothTypes() = fixture {
            repo,
            manager,
            handle
        ->
        repeat(15) { assertTrue(repo.add(handle, entry) is AppResult.Success) }
        val session = manager.open()
        val source = session.database.transactions().pages(
            range.start.toString(),
            range.endExclusive.toString()
        )
        val first = source.load(
            PagingSource.LoadParams.Refresh(null, 10, false)
        ) as PagingSource.LoadResult.Page
        assertEquals(10, first.data.size)
        assertEquals(15L, first.data.first().entry.id)
        assertEquals(1500L, repo.daily(handle, range).first().getValue(date).expenseFen)
        val next = source.load(
            PagingSource.LoadParams.Append(requireNotNull(first.nextKey), 10, false)
        )
            as PagingSource.LoadResult.Page
        assertEquals(5, next.data.size)
        assertEquals(1500L, repo.daily(handle, range).first().getValue(date).expenseFen)
        val income = entry.copy(categoryId = 35, type = TransactionType.INCOME)
        assertTrue(repo.add(handle, income) is AppResult.Success)
        assertTrue(repo.add(handle, entry.copy(date = date.minusDays(1))) is AppResult.Success)
        repo.close()
        val reopened = (repo.open() as AppResult.Success).data
        assertEquals(AppResult.Failure(AppError.STALE_SESSION), repo.add(handle, entry))
        val totals = repo.monthly(reopened, range).first()
        assertEquals(100L, totals.incomeFen)
        assertEquals(-1400L, totals.balanceFen)
        assertEquals(totals, repo.daily(reopened, range).first().getValue(date))
    }

    @Test
    fun categoryAndVersionFailuresCannotCommitRows() = fixture { repo, manager, handle ->
        val session = manager.open()
        val wrongType = entry.copy(type = TransactionType.INCOME)
        val rejected = AppResult.Failure(AppError.INVALID_CATEGORY)
        assertEquals(rejected, repo.add(handle, wrongType))
        manager.write(session) { it.execSQL("UPDATE categories SET is_enabled=0 WHERE id=1") }
        assertEquals(rejected, repo.add(handle, entry))
        manager.write(session) { db ->
            db.execSQL("UPDATE categories SET is_enabled=1 WHERE id=1")
            db.execSQL("UPDATE ledger_metadata SET revision=9223372036854775807")
        }
        assertEquals(AppResult.Failure(AppError.REVISION_LIMIT), repo.add(handle, entry))
        assertTrue(repo.daily(handle, range).first().isEmpty())
    }

    @Test
    fun suggestionsUseFrequencyThenLatestOriginalNameAndId() = fixture { repo, manager, handle ->
        val inputs = listOf(" KFC ", " kFc　", "A", "B") + (1..11).map { "条目$it" }
        inputs.forEach { assertTrue(repo.add(handle, entry.copy(name = it)) is AppResult.Success) }
        repo.add(handle, entry.copy(name = "kfc", date = date.minusDays(1)))
        repo.add(handle, entry.copy(name = "隔离", categoryId = 2))
        val suggestions = repo.names(handle, 1).first()
        assertEquals(listOf("kFc") + (11 downTo 3).map { "条目$it" }, suggestions)
        manager.write(manager.open()) { db ->
            db.query("SELECT revision FROM ledger_metadata").use {
                assertTrue(it.moveToFirst())
                assertEquals(17L, it.getLong(0))
            }
            db.query("SELECT name FROM transactions WHERE id=1 AND created_at=updated_at").use {
                assertTrue(it.moveToFirst())
                assertEquals(" KFC ", it.getString(0))
            }
        }
    }
}
