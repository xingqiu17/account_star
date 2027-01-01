package com.asterfall.accountbook.data.database

import androidx.paging.PagingSource
import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.database.dao.ChangeQuery
import com.asterfall.accountbook.data.database.dao.ExpenseFilterQuery
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.DataStoreSettingsRepository
import com.asterfall.accountbook.domain.change.AnalysisRequest
import com.asterfall.accountbook.domain.change.AnalyzeExpenses
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.ChangeWindow
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.CategorySaveResult
import com.asterfall.accountbook.domain.repository.LedgerAccess
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NameTransfer
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.repository.ThemeMode
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class TestRepositories(manager: LedgerSessionManager, calendar: LedgerCalendar) :
    LedgerAccess by RoomLedgerAccess(manager),
    CategoryRepository by RoomCategoryRepository(manager, calendar),
    TransactionRepository by RoomTransactionRepository(manager, calendar),
    StatisticsRepository by RoomStatisticsRepository()

private suspend fun LedgerSessionManager.revision() = write(open()) { db ->
    db.query("SELECT revision FROM ledger_metadata").use {
        check(it.moveToFirst())
        it.getLong(0)
    }
}

class LedgerRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)
    private val date = LocalDate.of(2026, 12, 1)
    private val range = MonthRange(YearMonth.from(date))
    private val entry = NewTransaction(Money(100), 1, TransactionType.EXPENSE, "测试", date)

    private fun fixture(
        block: suspend (TestRepositories, LedgerSessionManager, LedgerHandle) -> Unit
    ) = runBlocking {
        val store = ActiveLedgerStore(
            File(temp.root, "db/ledger.db"),
            File(temp.root, "files"),
            File(temp.root, "local")
        )
        val manager = LedgerSessionManager(context, store)
        val clock = Clock.fixed(Instant.parse("2026-12-19T00:00:00Z"), ZoneOffset.UTC)
        val repo = TestRepositories(manager, LedgerCalendar(clock))
        try {
            block(repo, manager, (repo.open() as AppResult.Success).data)
        } finally {
            manager.close()
        }
    }

    @Test
    fun changeAnalysisIsReadOnlyAndRespectsExactNameAndExclusions() = fixture {
            repo,
            manager,
            handle
        ->
        val previous = entry.copy(date = date.minusMonths(1), name = "KFC")
        repo.add(handle, previous)
        val excluded = (repo.add(handle, entry.copy(name = "KFC")) as AppResult.Success).data
        repo.add(handle, entry.copy(name = " kfc "))
        repo.add(handle, entry.copy(name = "KFC 店"))
        repo.add(handle, previous.copy(date = date.minusDays(1)))
        val version = manager.revision()
        val window = ChangeWindow.at(range.month, Baseline.PREVIOUS, date)
        val analyze = AnalyzeExpenses(RoomChangeRepository())
        val report = analyze(handle, AnalysisRequest(window, setOf(excluded)))
        assertEquals(200L, report.total.current.totalFen)
        assertEquals(100L, report.total.prior.totalFen)
        val name = report.categories.single().names.single { it.normalized == "kfc" }
        assertEquals(" kfc ", name.name)
        val filter = EvidenceFilter(window.spans, version, Evidence(1, "kfc"), setOf(excluded))
        val query = ChangeQuery(window.spans, filter.excluded).rows(filter)
        val source = manager.open().database.transactions().search(query.query())
        val rows = source.load(
            PagingSource.LoadParams.Refresh(null, 10, false)
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(" kfc ", "KFC"), rows.data.map { it.entry.name })
        assertEquals(300L, repo.observeCategoryShare(handle, range).first().single().amountFen)
        assertEquals(version, manager.revision())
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
        repo.close(handle)
        val reopened = (repo.open() as AppResult.Success).data
        assertEquals(AppResult.Failure(AppError.STALE_SESSION), repo.add(handle, entry))
        val totals = repo.monthly(reopened, range).first()
        assertEquals(100L, totals.incomeFen)
        assertEquals(-1400L, totals.balanceFen)
        assertEquals(totals, repo.daily(reopened, range).first().getValue(date))
    }

    @Test
    fun transferRechecksScopePreservesRowsAndSkipsTarget() = fixture { repo, manager, h ->
        val type = TransactionType.EXPENSE
        val source = repo.enabled(h).first().single { it.id == 1L }
        repo.add(h, entry.copy(name = " AbC "))
        repo.add(h, entry.copy(categoryId = 2, name = "abc", date = date.minusMonths(1)))
        repo.add(h, entry.copy(categoryId = 3, name = "ABC"))
        repo.add(h, entry.copy(name = "ABCD"))
        repo.add(h, entry.copy(categoryId = 35, type = TransactionType.INCOME, name = "ABC"))
        suspend fun rows() = repo.nameGroups(h, type).first().filter { it.normalizedName == "abc" }
        val expected = rows()
        val all = NameTransfer(source, 3, "abc", true, expected)
        val one = all.copy(
            allCategories = false,
            expected = expected.filter {
                it.categoryId == 1L
            }
        )
        val revision = manager.revision()
        assertEquals(
            AppResult.Failure(AppError.INVALID_CATEGORY),
            repo.transfer(h, all.copy(targetId = 35))
        )
        assertEquals(AppResult.Success(Unit), repo.transfer(h, one))
        assertEquals(AppResult.Failure(AppError.TRANSACTION_CONFLICT), repo.transfer(h, all))
        val next = repo.enabled(h).first().single { it.id == 2L }
        assertEquals(
            AppResult.Success(Unit),
            repo.transfer(h, all.copy(source = next, expected = rows()))
        )
        assertEquals(revision + 2, manager.revision())
        assertEquals(3, rows().single().count)
        suspend fun read(id: Long) = (repo.getById(h, id) as AppResult.Success).data
        assertEquals(" AbC ", read(1).name)
        assertEquals(date.minusMonths(1), read(2).date)
        assertTrue(read(1).updatedAt > read(3).updatedAt)
        assertEquals(1L, read(4).category.id)
        assertEquals(35L, read(5).category.id)
    }

    @Test
    fun categoryRemovalRollsBackAndProtectsMappings() = fixture { repo, manager, h ->
        val type = TransactionType.EXPENSE
        val id = (repo.create(h, type, "甲", "meal") as CategorySaveResult.Saved).id
        repo.add(h, entry.copy(categoryId = id))
        val mappings = RoomCaptureMappingRepository(manager)
        val draft = CaptureMappingDraft(type = type, sourceName = "测试", targetCategoryId = id)
        val mapping = (CaptureMappingRules.validate(draft) as AppResult.Success).data
        assertTrue(mappings.save(h, mapping, null) is AppResult.Success)
        repo.setEnabled(h, id, false)
        val source = repo.observeAll(h).first().single { it.id == id }
        assertTrue(repo.usage(h, id).mapped)
        val blocked = AppResult.Failure(AppError.CATEGORY_MAPPED)
        assertEquals(blocked, repo.removeCategory(h, source, 1, 2))
        mappings.delete(h, mappings.observe(h, type).first().single())
        val revision = manager.revision()
        val stale = AppResult.Failure(AppError.TRANSACTION_CONFLICT)
        assertEquals(stale, repo.removeCategory(h, source, 2, 2))
        assertEquals(stale, repo.removeCategory(h, source, 0, null))
        assertEquals(1, repo.usage(h, id).count)
        assertEquals(revision, manager.revision())
        assertEquals(AppResult.Success(Unit), repo.removeCategory(h, source, 1, 2))
        assertEquals(revision + 1, manager.revision())
        assertEquals(2L, (repo.getById(h, 1) as AppResult.Success).data.category.id)
        assertTrue(repo.observeAll(h).first().none { it.id == id })
        assertTrue(repo.create(h, type, "甲", "meal") is CategorySaveResult.Saved)
        val empty = repo.enabled(h).first().single { it.name == "甲" }
        assertEquals(AppResult.Success(Unit), repo.removeCategory(h, empty, 0, null))
    }

    @Test
    fun reorderRequiresCurrentEnabledSetAndAdvancesOnce() = fixture { repo, manager, h ->
        val type = TransactionType.EXPENSE
        suspend fun ids() = repo.enabled(h).first().filter { it.type == type }.map { it.id }
        val original = ids()
        val reverse = original.reversed()
        assertEquals(AppResult.Success(Unit), repo.reorder(h, type, reverse))
        assertEquals(reverse, ids())
        assertEquals(AppResult.Success(Unit), repo.reorder(h, type, reverse))
        assertEquals(1L, manager.revision())
        val created = repo.create(h, type, "新增类别", "meal") as CategorySaveResult.Saved
        assertEquals(reverse + created.id, ids())
        val invalid = AppResult.Failure(AppError.INVALID_CATEGORY)
        assertEquals(invalid, repo.reorder(h, type, original))
        assertEquals(invalid, repo.reorder(h, type, original + 35L))
        assertEquals(invalid, repo.reorder(h, type, original + original.first()))
        repo.setEnabled(h, reverse.first(), false)
        assertEquals(invalid, repo.reorder(h, type, reverse + created.id))
        repo.setEnabled(h, reverse.first(), true)
        assertEquals(reverse.drop(1) + created.id + reverse.first(), ids())
        assertEquals(4L, manager.revision())
    }

    @Test
    fun concurrentDisableAndReorderCommitInOneOfTwoOrders() = fixture { repo, manager, h ->
        val type = TransactionType.INCOME
        suspend fun ids() = repo.enabled(h).first().filter { it.type == type }.map { it.id }
        val before = ids()
        val result = coroutineScope {
            val order = async { repo.reorder(h, type, before.reversed()) }
            val disable = async { repo.setEnabled(h, before.first(), false) }
            assertEquals(AppResult.Success(Unit), disable.await())
            order.await()
        }
        if (result is AppResult.Success) {
            assertEquals(before.drop(1).reversed(), ids())
            assertEquals(2L, manager.revision())
        } else {
            assertEquals(AppResult.Failure(AppError.INVALID_CATEGORY), result)
            assertEquals(before.drop(1), ids())
            assertEquals(1L, manager.revision())
        }
    }

    @Test
    fun editsKeepIdentityAndRejectStaleOrMissingRows() = fixture { repo, manager, h ->
        repo.add(h, entry)
        val row = (repo.getById(h, 1) as AppResult.Success).data
        val edit = UpdateTransaction(1, row.updatedAt, row.amount, 1, entry.type, row.name, date)
        assertEquals(AppResult.Success(1L), repo.update(h, edit))
        assertEquals(1L, manager.revision())
        repo.setEnabled(h, 1, false)
        val renamed = edit.copy(name = "修改")
        assertEquals(AppResult.Success(1L), repo.update(h, renamed))
        assertEquals(AppResult.Failure(AppError.TRANSACTION_CONFLICT), repo.update(h, edit))
        val current = (repo.getById(h, 1) as AppResult.Success).data
        assertEquals(row.createdAt, current.createdAt)
        val move = renamed.copy(
            expectedUpdatedAt = current.updatedAt,
            categoryId = 35,
            type = TransactionType.INCOME,
            date = date.minusDays(1)
        )
        assertEquals(AppResult.Success(1L), repo.update(h, move))
        assertTrue(repo.daily(h, range).first().isEmpty())
        val previous = MonthRange(YearMonth.from(move.date))
        assertEquals(100L, repo.monthly(h, previous).first().incomeFen)
        assertEquals(100L, repo.daily(h, previous).first().getValue(move.date).incomeFen)
        assertEquals(AppResult.Success(Unit), repo.delete(h, 1))
        val missing = AppResult.Failure(AppError.TRANSACTION_NOT_FOUND)
        assertEquals(missing, repo.update(h, move))
        assertEquals(missing, repo.delete(h, 1))
        assertEquals(5L, manager.revision())
    }

    @Test
    fun systemCategoriesCannotBeCreatedRenamedOrToggled() = fixture { repo, manager, h ->
        val duplicate = CategorySaveResult.Failed(AppError.CATEGORY_DUPLICATE)
        assertEquals(duplicate, repo.create(h, entry.type, " 未定义 ", "meal"))
        assertEquals(duplicate, repo.rename(h, 1, "未定义"))
        assertEquals(
            CategorySaveResult.Failed(AppError.INVALID_ICON),
            repo.create(h, entry.type, "测试", "undefined")
        )
        for (id in 40L..41L) {
            val invalid = AppError.INVALID_CATEGORY
            assertEquals(CategorySaveResult.Failed(invalid), repo.rename(h, id, "测试"))
            assertEquals(AppResult.Failure(invalid), repo.setEnabled(h, id, true))
            assertEquals(AppResult.Failure(invalid), repo.setEnabled(h, id, false))
        }
        assertEquals(0L, manager.revision())
    }

    @Test
    fun categoriesAndSuggestionsFollowChanges() = fixture { repo, manager, h ->
        val type = entry.type
        val saved = repo.create(h, type, "A", "meal") as CategorySaveResult.Saved
        val id = saved.id
        repo.rename(h, id, "A")
        repo.setEnabled(h, id, true)
        assertEquals(1L, manager.revision())
        repo.add(h, entry.copy(categoryId = id))
        repo.add(h, entry.copy(name = "另一个"))
        repo.rename(h, id, "B")
        val item = repo.observeAllWithCount(h).first().single { it.category.id == id }
        assertEquals(1L, item.transactionCount)
        val row = (repo.getById(h, 1) as AppResult.Success).data
        assertEquals("B", row.category.name)
        val edit = UpdateTransaction(1, row.updatedAt, row.amount, 1, type, "改名", date)
        repo.update(h, edit)
        assertTrue(repo.names(h, id).first().isEmpty())
        assertEquals(listOf("另一个", "改名"), repo.names(h, 1).first())
        repo.delete(h, 2)
        assertEquals(listOf("改名"), repo.names(h, 1).first())
        repo.setEnabled(h, id, false)
        val duplicate = CategorySaveResult.DuplicateDisabled(id)
        assertEquals(duplicate, repo.create(h, type, " b ", "game"))
        assertEquals(duplicate, repo.rename(h, 1, "B"))
        assertEquals(7L, manager.revision())
    }

    @Test
    fun twoConcurrentDisablesLeaveOneIncome() = fixture { repo, manager, h ->
        for (id in 35L..37L) repo.setEnabled(h, id, false)
        val results = coroutineScope {
            (38L..39L).map { async { repo.setEnabled(h, it, false) } }.awaitAll()
        }
        assertEquals(1, results.count { it is AppResult.Success })
        assertTrue(results.contains(AppResult.Failure(AppError.LAST_ENABLED_CATEGORY)))
        assertEquals(1, repo.enabled(h).first().count { it.type == TransactionType.INCOME })
        assertEquals(4L, manager.revision())
    }

    @Test
    fun expenseSearchAndChartsAgreeAcrossPagesAndMonths() = fixture { repo, manager, h ->
        val previous = date.minusDays(1)
        val matching = entry.copy(name = "A%_")
        repeat(12) { repo.add(h, matching) }
        repo.add(h, matching.copy(categoryId = 2, date = previous))
        repo.add(h, matching.copy(categoryId = 3))
        repo.add(h, matching.copy(name = "Axx"))
        repo.add(h, matching.copy(type = TransactionType.INCOME, categoryId = 35))
        repo.setEnabled(h, 2, false)
        val filter = ExpenseFilter(" a%_ ", previous, date, setOf(1, 2))
        val dao = manager.open().database.transactions()
        val source = dao.search(ExpenseFilterQuery(filter).rows())
        val first = source.load(
            PagingSource.LoadParams.Refresh(null, 10, false)
        ) as PagingSource.LoadResult.Page
        val next = source.load(
            PagingSource.LoadParams.Append(requireNotNull(first.nextKey), 10, false)
        ) as PagingSource.LoadResult.Page
        val rows = first.data + next.data
        assertEquals(13, rows.size)
        assertEquals(2L, rows.last().category.id)
        val summary = repo.observeExpenseSummary(h, filter).first()
        assertEquals(ExpenseSummary(13, rows.sumOf { it.entry.amountFen }), summary)
        assertEquals(
            mapOf(date to 1200L, previous to 100L),
            repo.observeSearchDailyTotals(h, filter).first()
        )
        val shares = repo.observeCategoryShare(h, range).first()
        assertEquals(listOf(1300L, 100L), shares.map { it.amountFen })
        assertEquals(1400L, repo.observeDailyTrend(h, range).first().single().amountFen)
        val many = filter.copy(categoryIds = (1L..1100L).toSet())
        assertEquals(ExpenseSummary(14, 1400), repo.observeExpenseSummary(h, many).first())
        val invalidated = CompletableDeferred<Unit>()
        source.registerInvalidatedCallback { invalidated.complete(Unit) }
        repo.rename(h, 2, "新名")
        withTimeout(5000) { invalidated.await() }
        val refreshed = dao.search(ExpenseFilterQuery(filter).rows()).load(
            PagingSource.LoadParams.Refresh(null, 20, false)
        ) as PagingSource.LoadResult.Page
        assertEquals("新名", refreshed.data.last().category.name)
    }

    @Test
    fun activeSearchObservesExpenseBecomingIncome() = fixture { repo, _, h ->
        repo.add(h, entry)
        val row = (repo.getById(h, 1) as AppResult.Success).data
        val edit =
            UpdateTransaction(
                1,
                row.updatedAt,
                row.amount,
                35,
                TransactionType.INCOME,
                row.name,
                date
            )
        val summary = repo.observeExpenseSummary(h, ExpenseFilter())
        var edited = false
        val result = withTimeout(5000) {
            summary.first {
                if (!edited) {
                    assertEquals(1L, it.count)
                    edited = true
                    repo.update(h, edit)
                }
                it.count == 0L
            }
        }
        assertEquals(ExpenseSummary(0, 0), result)
    }

    @Test
    fun themePersistsOutsideLedger() = fixture { _, manager, _ ->
        repeat(2) { index ->
            val job = Job()
            val prefs = DataStoreSettingsRepository(CoroutineScope(Dispatchers.IO + job)) {
                File(temp.root, "appearance.preferences_pb")
            }
            try {
                if (index == 0) prefs.setTheme(ThemeMode.DARK)
                assertEquals(ThemeMode.DARK, prefs.observeTheme().first())
            } finally {
                job.cancelAndJoin()
            }
        }
        assertEquals(0L, manager.revision())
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
