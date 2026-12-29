package com.asterfall.accountbook.feature.entry

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.CategoryRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.NewTransaction
import com.asterfall.accountbook.domain.repository.TransactionRepository
import com.asterfall.accountbook.domain.repository.UpdateTransaction
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.usecase.ledger.DeleteTransactionUseCase
import com.asterfall.accountbook.domain.usecase.ledger.EntryMode
import com.asterfall.accountbook.domain.usecase.ledger.SaveTransactionUseCase
import com.asterfall.accountbook.feature.settings.FakeCategories
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EntryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var now = Instant.parse("2026-12-19T00:00:00Z")
    private val calendar = LedgerCalendar(object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = Clock.fixed(now, zone)
        override fun instant() = now
    })
    private val month = YearMonth.from(calendar.today())
    private val outcomes = Channel<AppResult<Long>>(Channel.UNLIMITED)
    private val entries = mutableListOf<NewTransaction>()
    private var updateError = AppError.TRANSACTION_CONFLICT
    private var updates = 0
    private val deletions = mutableListOf<Long>()
    private val handle = object : LedgerHandle {
        override val invalidation = emptyFlow<AppError>()
    }
    private val store = object : TransactionRepository {
        override fun searchExpenses(handle: LedgerHandle, filter: ExpenseFilter) =
            error("unexpected")
        override suspend fun getById(handle: LedgerHandle, id: Long): AppResult<Transaction> {
            if (id != 1L) return AppResult.Failure(AppError.TRANSACTION_NOT_FOUND)
            val category = Category(2, TransactionType.EXPENSE, "餐饮", "meal", true, false)
            val row = Transaction(1, category, "原名", Money(100020), calendar.today(), 1, 2)
            return AppResult.Success(row)
        }

        override suspend fun update(handle: LedgerHandle, command: UpdateTransaction) =
            AppResult.Failure(updateError).also { updates++ }
        override suspend fun delete(handle: LedgerHandle, id: Long) =
            AppResult.Success(Unit).also { deletions.add(id) }

        override suspend fun add(handle: LedgerHandle, entry: NewTransaction): AppResult<Long> {
            entries.add(entry)
            return outcomes.receive()
        }

        override fun pages(handle: LedgerHandle, range: MonthRange) =
            emptyFlow<PagingData<Transaction>>()
        override fun names(handle: LedgerHandle, categoryId: Long) = flowOf(listOf("候选"))
    }
    private lateinit var model: EntryViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        model = newModel()
        model.attach(handle)
        fill()
    }

    @Test
    fun warmCategoriesAreAvailableBeforeCollectionAndReplacedByLiveData() {
        val warm = listOf(Category(2, TransactionType.EXPENSE, "餐饮", "meal", true, false))
        val live = object : CategoryRepository by FakeCategories() {
            override fun enabled(handle: LedgerHandle) = flowOf(emptyList<Category>())
        }
        model = newModel(live)
        model.attach(handle, initialCategories = warm)
        assertEquals(warm, model.state.value.categories)
        dispatcher.scheduler.runCurrent()
        assertEquals(emptyList<Category>(), model.state.value.categories)
    }

    private fun newModel(categories: CategoryRepository = FakeCategories()) = EntryViewModel(
        categories,
        store,
        SaveTransactionUseCase(store, calendar),
        DeleteTransactionUseCase(store),
        calendar
    )

    @Test
    fun panelPreservesDraftAcrossReselectionAndBackLayers() {
        model = newModel()
        model.attach(handle)
        assertFalse(model.state.value.panelOpen)
        assertEquals(EntryBack.EXIT, model.state.value.backAction(false))
        fill()
        model.date(calendar.today().minusDays(2))
        val draft = model.state.value.draft
        assertEquals(EntryBack.AMOUNT, model.state.value.backAction(true))
        assertEquals(EntryBack.COLLAPSE, model.state.value.backAction(false))
        model.collapse()
        assertEquals(EntryBack.EXIT, model.state.value.backAction(false))
        model.category(1)
        assertTrue(model.state.value.panelOpen)
        assertEquals(draft, model.state.value.draft)
        model.category(2)
        assertTrue(model.state.value.panelOpen)
        assertEquals(draft.copy(categoryId = 2), model.state.value.draft)
        model.type(TransactionType.INCOME)
        assertFalse(model.state.value.panelOpen)
        val income = draft.copy(type = TransactionType.INCOME, categoryId = null)
        assertEquals(income, model.state.value.draft)
    }

    @Test
    fun nextClosesPanelAndKeepsCrossMonthNotice() {
        outcomes.trySend(AppResult.Success(1))
        model.submit(SaveIntent.NEXT, month.minusMonths(1))
        assertEquals(EntryBack.IGNORE, model.state.value.backAction(false))
        assertEquals(EntryBack.IGNORE, model.state.value.backAction(true))
        dispatcher.scheduler.runCurrent()
        val state = model.state.value
        assertFalse(state.panelOpen)
        assertEquals(month, state.notice)
        assertEquals("", state.draft.name)
        assertEquals("", state.draft.amount)
        assertEquals(EntryBack.EXIT, state.backAction(false))
    }

    @Test
    fun undefinedOriginalIsReadOnlyUntilReplaced() {
        model = newModel()
        model.attach(handle, EntryMode.Edit(1))
        dispatcher.scheduler.runCurrent()
        val initial = model.state.value
        val row = requireNotNull(initial.original)
        val hidden = row.category.copy(name = "未定义", iconKey = "undefined")
        val editing = initial.copy(original = row.copy(category = hidden))
        val normal = row.category.copy(id = 3, isEnabled = true)
        assertEquals(listOf(hidden, normal), editing.gridOptions(listOf(normal)))
        val changed = editing.copy(draft = editing.draft.copy(categoryId = normal.id))
        assertEquals(listOf(normal), changed.gridOptions(listOf(normal)))
    }

    @Test
    fun editLoadsCleanBaselineAndKeepsConflictLocal() {
        model = newModel()
        model.attach(handle, EntryMode.Edit(1))
        assertTrue(model.state.value.locked)
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        val initial = model.state.value
        assertFalse(initial.dirty)
        assertTrue(initial.panelOpen)
        model.collapse()
        assertEquals(EntryBack.EXIT, model.state.value.backAction(false))
        assertEquals("1000.2", initial.baseline.amount)
        assertEquals(false, initial.gridOptions(emptyList())?.single()?.isEnabled)
        model.type(TransactionType.INCOME)
        model.type(TransactionType.EXPENSE)
        assertTrue(model.state.value.gridOptions(emptyList()).orEmpty().isEmpty())
        model.category(1)
        model.name("修改")
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(AppError.TRANSACTION_CONFLICT, model.state.value.error)
        assertNull(model.state.value.fault)
        assertEquals("原名", model.state.value.original?.name)
        model.submit(SaveIntent.DELETE, month)
        dispatcher.scheduler.runCurrent()
        assertTrue(model.state.value.deleted)
        assertTrue(entries.isEmpty())
    }

    @Test
    fun confirmedDeleteOverridesFailedEditRetry() {
        updateError = AppError.NO_SPACE
        model = newModel()
        model.attach(handle, EntryMode.Edit(1))
        dispatcher.scheduler.runCurrent()
        model.amount("12.34")
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(SaveIntent.RETURN, model.state.value.retry)
        model.submit(SaveIntent.DELETE, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(1, updates)
        assertEquals(listOf(1L), deletions)
        assertTrue(model.state.value.deleted)
        assertNull(model.state.value.retry)
        assertNull(model.state.value.completed)
    }

    @Test
    fun missingEditNeverAddsOrFaults() {
        model = newModel()
        model.attach(handle, EntryMode.Edit(99))
        dispatcher.scheduler.runCurrent()
        assertEquals(AppError.TRANSACTION_NOT_FOUND, model.state.value.error)
        assertNull(model.state.value.fault)
        assertTrue(model.state.value.locked)
    }

    private fun fill() {
        model.amount("1.20")
        model.name("测试")
        model.category(1)
        dispatcher.scheduler.runCurrent()
    }

    @After
    fun finish() {
        Dispatchers.resetMain()
    }

    @Test
    fun physicalAndCustomKeysUseLatestDraftAndConsumeOnlyDown() {
        model.amount("12.")
        val before = model.state.value
        var pastes = 0
        fun key(down: Boolean, char: Char) =
            AmountKey(down, char, char == '\b', char == 'v').consume(model::press) {
                pastes++
                model.amount("9")
            }
        assertTrue(key(true, '5'))
        assertFalse(key(false, '5'))
        assertEquals(before.draft.copy(amount = "12.5"), model.state.value.draft)
        assertEquals(before.names, model.state.value.names)
        model.press("6")
        assertTrue(key(true, '\b'))
        assertFalse(key(false, '\b'))
        assertEquals("12.5", model.state.value.draft.amount)
        assertTrue(key(true, 'v'))
        assertFalse(key(false, 'v'))
        assertEquals(1, pastes)
        model.press("")
        key(true, '5')
        key(true, '.')
        model.press("1")
        assertFalse(key(true, 'x'))
        assertEquals("5.1", model.state.value.draft.amount)
    }

    @Test
    fun doubleTapAndAlternatingButtonsOnlyWriteOnce() {
        model.submit(SaveIntent.RETURN, month)
        model.submit(SaveIntent.NEXT, month)
        model.name("不可修改")
        dispatcher.scheduler.runCurrent()
        assertEquals(1, entries.size)
        assertEquals("测试", model.state.value.draft.name)
        outcomes.trySend(AppResult.Success(1))
        dispatcher.scheduler.runCurrent()
        assertEquals(month, model.state.value.completed)
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(1, entries.size)
    }

    @Test
    fun syncMovesDefaultAndBaselineButNotManualOrEditedDates() {
        val initial = calendar.today()
        model.syncToday(initial.plusDays(1))
        assertEquals(initial.plusDays(1), model.state.value.baseline.date)
        assertEquals(initial.plusDays(1), model.state.value.draft.date)
        assertEquals("测试", model.state.value.draft.name)
        model.date(initial.minusDays(1))
        model.syncToday(initial.plusDays(2))
        assertEquals(initial.minusDays(1), model.state.value.draft.date)
        model.date(initial)
        model.syncToday(initial.plusDays(2))
        assertEquals(initial.plusDays(2), model.state.value.draft.date)
        model = newModel()
        model.attach(handle, EntryMode.Edit(1))
        dispatcher.scheduler.runCurrent()
        model.date(initial)
        model.syncToday(initial.plusDays(1))
        assertEquals(initial, model.state.value.draft.date)
    }

    @Test
    fun failedWriteAcrossMidnightResyncsBeforeRetry() {
        val first = calendar.today()
        model.submit(SaveIntent.NEXT, month)
        dispatcher.scheduler.runCurrent()
        now = now.plusSeconds(86400)
        model.syncToday(calendar.today())
        outcomes.trySend(AppResult.Failure(AppError.WRITE_FAILED))
        dispatcher.scheduler.runCurrent()
        assertEquals(calendar.today(), model.state.value.baseline.date)
        assertEquals(calendar.today(), model.state.value.draft.date)
        assertEquals(AppError.WRITE_FAILED, model.state.value.error)
        outcomes.trySend(AppResult.Success(1))
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(listOf(first, first.plusDays(1)), entries.map { it.date })
    }

    @Test
    fun submitChecksTodayEvenBeforeRouteRefresh() {
        now = now.plusSeconds(86400)
        outcomes.trySend(AppResult.Success(1))
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(calendar.today(), entries.single().date)
    }

    @Test
    fun nextUsesLatestTodayWhenSaveSpansMidnight() {
        model.submit(SaveIntent.NEXT, month)
        dispatcher.scheduler.runCurrent()
        now = now.plusSeconds(86400)
        model.syncToday(calendar.today())
        assertEquals(calendar.today().minusDays(1), model.state.value.draft.date)
        outcomes.trySend(AppResult.Success(1))
        dispatcher.scheduler.runCurrent()
        assertEquals(calendar.today(), model.state.value.draft.date)
        assertFalse(model.state.value.dirty)
    }

    @Test
    fun retryRetainsContinuousIntentAndResetsBaseline() {
        model.date(calendar.today().minusDays(1))
        outcomes.trySend(AppResult.Failure(AppError.NO_SPACE))
        model.submit(SaveIntent.NEXT, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(SaveIntent.NEXT, model.state.value.retry)
        assertTrue(model.state.value.panelOpen)
        assertEquals("测试", model.state.value.draft.name)
        outcomes.trySend(AppResult.Success(1))
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        val state = model.state.value
        assertNull(state.completed)
        assertFalse(state.panelOpen)
        assertFalse(state.dirty)
        model.syncToday(calendar.today().plusDays(1))
        assertEquals(calendar.today().minusDays(1), model.state.value.draft.date)
        assertTrue(state.names.isEmpty())
        assertNull(state.draft.categoryId)
        fill()
        outcomes.trySend(AppResult.Success(2))
        model.submit(SaveIntent.RETURN, month)
        dispatcher.scheduler.runCurrent()
        assertEquals(3, entries.size)
        assertEquals(entries[1], entries[2])
    }

    @Test
    fun switchingDirectionClearsCategoryAndBlocksInvalidEdits() {
        assertEquals(listOf("候选"), model.state.value.names)
        model.type(TransactionType.INCOME)
        model.amount("1.203")
        model.name("测试\t")
        val state = model.state.value
        assertNull(state.draft.categoryId)
        assertTrue(state.names.isEmpty())
        assertEquals("1.20", state.draft.amount)
        assertEquals("测试", state.draft.name)
        assertEquals(AppError.INVALID_NAME_CHARACTER, state.error)
    }
}
