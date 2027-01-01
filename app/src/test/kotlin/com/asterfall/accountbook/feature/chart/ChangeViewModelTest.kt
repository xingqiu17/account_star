package com.asterfall.accountbook.feature.chart

import androidx.paging.PagingData
import com.asterfall.accountbook.domain.change.AnalysisRequest
import com.asterfall.accountbook.domain.change.AnalyzeExpenses
import com.asterfall.accountbook.domain.change.Baseline
import com.asterfall.accountbook.domain.change.CategoryChange
import com.asterfall.accountbook.domain.change.ChangeRepository
import com.asterfall.accountbook.domain.change.ChangeSnapshot
import com.asterfall.accountbook.domain.change.Evidence
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.change.Fraction
import com.asterfall.accountbook.domain.change.SelectedExpense
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.feature.ExpenseSession
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@Suppress("MagicNumber")
@OptIn(ExperimentalCoroutinesApi::class)
class ChangeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val today = LocalDate.of(2026, 7, 15)
    private val month = YearMonth.from(today)
    private val category = Category(1, TransactionType.EXPENSE, "测试", "meal", true, true)
    private val first = Transaction(1, category, "测试", Money(30000), today, 1, 1)
    private val second = first.copy(id = 2, amount = Money(60000), date = today.minusMonths(1))
    private val store = TestStore()
    private val model = ChangeViewModel(AnalyzeExpenses(store), dispatcher)
    private val report get() = requireNotNull(model.report)

    private inner class TestStore : ChangeRepository {
        var rows = listOf(first, second)
        var fail = false
        var late = false
        val revision = MutableStateFlow(1L)
        val calls = mutableListOf<AnalysisRequest>()
        override fun revisions(handle: LedgerHandle) = revision
        override fun pages(handle: LedgerHandle, filter: EvidenceFilter) =
            flowOf(PagingData.empty<Transaction>())
        override suspend fun read(handle: LedgerHandle, request: AnalysisRequest): ChangeSnapshot {
            calls.add(request)
            check(!fail)
            if (late) withContext(NonCancellable) { delay(100) }
            val valid = rows.filter { row -> request.window.spans.any { row.date in it } }
            val selected = valid.filter { it.id in request.excluded || it.id in request.draft }
                .associate { it.id to SelectedExpense(it.date, it.amount.fen) }
            val stats = ExpenseComparison(
                request.window.spans.map { span ->
                    val hits = valid.filter { it.date in span && it.id !in request.excluded }
                    ExpenseSummary(hits.size.toLong(), hits.sumOf { it.amount.fen })
                }
            )
            return ChangeSnapshot(
                revision.value,
                listOf(CategoryChange(category, stats, emptyList())),
                emptyList(),
                selected
            )
        }
    }

    private fun flush() = dispatcher.scheduler.runCurrent()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        model.bind(ExpenseSession, month, today)
    }

    @After
    fun tearDown() {
        model.visible(false)
        flush()
        Dispatchers.resetMain()
    }

    private fun show() {
        model.visible(true)
        flush()
    }

    private fun exclude() {
        show()
        model.adjust()
        flush()
        model.draft!!.toggle(first)
        model.applySelection()
        flush()
    }

    @Test
    fun noPreloadNoRepeatedStatisticsAndRetainOnRecreation() {
        flush()
        assertTrue(store.calls.isEmpty())
        exclude()
        assertEquals(0, report.total.current.count)
        assertTrue(report.comparable)
        model.visible(false)
        model.bind(ExpenseSession, month, today)
        show()
        assertEquals(2, store.calls.size)
        assertTrue(model.adjusted)
        assertEquals(setOf(1L), report.filter(0, Evidence(1), null).excluded)
        assertTrue(report.filter(0, null, null).excluded.isEmpty())
        model.applySelection(restore = true)
        flush()
        assertEquals(30000, report.total.current.totalFen)
        assertFalse(model.adjusted)
    }

    @Test
    fun cancelAndRestoreSingleRowsKeepBothSidesSeparate() {
        exclude()
        model.adjust(1)
        flush()
        val draft = model.draft!!
        draft.toggle(second)
        assertEquals(ExpenseSummary(1, 30000), draft.current)
        assertEquals(ExpenseSummary(1, 60000), draft.previous)
        draft.clear()
        model.discard()
        assertEquals(setOf(1L), report.excluded.keys)
        model.adjust()
        flush()
        model.draft!!.toggle(first)
        model.draft!!.toggle(second)
        model.applySelection()
        flush()
        assertEquals(setOf(2L), report.excluded.keys)
        assertNull(report.total.rate)
    }

    @Test
    fun editsRecheckDraftAndInvalidIdsNeverReturn() {
        exclude()
        model.adjust()
        flush()
        store.rows =
            listOf(
                first.copy(amount = Money(333), name = "新", category = category.copy(id = 2)),
                second
            )
        store.revision.value++
        flush()
        assertTrue(model.refreshed)
        assertEquals(333, report.excluded.getValue(1L).fen)
        assertEquals(333, model.draft!!.current.totalFen)
        store.rows = listOf(first.copy(date = today.minusMonths(2)), second)
        store.revision.value++
        flush()
        assertTrue(model.draft!!.ids.isEmpty())
        assertFalse(model.adjusted)
        store.rows = listOf(first, second)
        store.revision.value++
        flush()
        assertFalse(model.adjusted)
    }

    @Test
    fun staleApplyRequiresReviewAfterConcurrentWrite() {
        show()
        model.adjust()
        flush()
        model.draft!!.toggle(first)
        store.rows = listOf(first.copy(amount = Money(777)), second)
        store.revision.value++
        model.applySelection()
        flush()
        assertFalse(model.adjusted)
        assertTrue(model.refreshed)
        assertEquals(777, model.draft!!.current.totalFen)
        model.applySelection()
        flush()
        assertTrue(model.adjusted)
    }

    @Test
    fun changedRangeModeAndReplacedSessionForgetSelections() {
        exclude()
        model.bind(ExpenseSession, month, today.plusDays(1))
        flush()
        assertFalse(model.adjusted)
        exclude()
        model.bind(ExpenseSession, month, today, Baseline.THREE)
        flush()
        assertFalse(model.adjusted)
        exclude()
        val next = object : LedgerHandle {
            override val invalidation = emptyFlow<AppError>()
        }
        model.bind(next, month, today)
        assertNull(model.report)
        flush()
        assertFalse(model.adjusted)
        assertEquals(Baseline.PREVIOUS, report.window.mode)
        val restarted = ChangeViewModel(AnalyzeExpenses(store), dispatcher)
        restarted.bind(next, month, today)
        assertFalse(restarted.adjusted)
    }

    @Test
    fun obsoleteReadCannotOverwriteLatestMonthAndRetryRecovers() {
        store.late = true
        show()
        store.late = false
        model.bind(ExpenseSession, month.minusMonths(1), today)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(month.minusMonths(1), report.window.month)
        store.fail = true
        model.bind(ExpenseSession, month, today)
        flush()
        assertTrue(model.failed)
        store.fail = false
        model.retry()
        flush()
        assertFalse(model.failed)
        assertEquals(month, report.window.month)
    }

    @Test
    fun multiMonthEvidenceAndPinnedAdjustmentDoNotLeakIntoEachOther() {
        model.bind(ExpenseSession, month, today, Baseline.THREE)
        show()
        val exact = Evidence(1, "测试")
        val old = report.filter(ALL_PREVIOUS, exact, null)
        assertEquals(3, old.spans.size)
        assertEquals(exact, old.evidence)
        assertEquals(month.minusMonths(2), report.filter(2, exact, null).spans.single().month)
        val record = Evidence(1, transactionId = 1)
        assertEquals(1L, report.filter(0, record, null).evidence?.transactionId)
        assertNull(report.filter(ALL_PREVIOUS, record, null).evidence?.transactionId)
        assertEquals(setOf(1L), report.filter(0, null, first).excluded)
        model.adjust(1)
        flush()
        assertTrue(model.draft!!.ids.isEmpty())
        model.draft!!.toggle(second)
        model.applySelection()
        flush()
        assertTrue(report.filter(ALL_PREVIOUS, null, null).excluded.isEmpty())
        assertEquals(setOf(2L), report.filter(ALL_PREVIOUS, exact, null).excluded)
        assertEquals(2, report.missing.size)
    }

    @Test
    fun shortMonthPreservesSelectionOnlyWhileActualSpansStayEqual() {
        val march = LocalDate.of(2027, 3, 29)
        store.rows = listOf(first.copy(date = march.minusDays(1)))
        model.bind(ExpenseSession, YearMonth.from(march), march)
        show()
        model.adjust()
        flush()
        model.draft!!.toggle(store.rows.single())
        model.applySelection()
        flush()
        model.bind(ExpenseSession, YearMonth.from(march), march.plusDays(1))
        flush()
        assertTrue(model.adjusted)
        model.bind(ExpenseSession, YearMonth.from(march), march.plusMonths(1))
        flush()
        assertFalse(model.adjusted)
    }

    @Test
    fun writesDuringScrollWaitForBothListsAndDoNotRestartOnEachGesture() {
        show()
        model.motion.overview.value = true
        store.revision.value++
        flush()
        assertEquals(1, store.calls.size)
        model.motion.evidence.value = true
        model.motion.overview.value = false
        store.revision.value++
        flush()
        assertEquals(1, report.snapshot.revision)
        model.motion.evidence.value = false
        flush()
        assertEquals(3, report.snapshot.revision)
        model.motion.overview.value = true
        model.motion.overview.value = false
        flush()
        assertEquals(2, store.calls.size)
    }

    @Test
    fun aReadAlreadyRunningDoesNotPublishUntilTheListStops() {
        store.late = true
        show()
        model.motion.overview.value = true
        dispatcher.scheduler.advanceUntilIdle()
        assertNull(model.report)
        model.motion.overview.value = false
        flush()
        assertEquals(1, report.snapshot.revision)
    }

    @Test
    fun percentagesSuppressNegativeZeroAndMonthlyCountsKeepOneDecimal() {
        assertNull(Fraction(-1, 10000).percent())
        assertEquals("−0.1%", Fraction(-1, 2000).percent())
        assertEquals("20.5%", Fraction(48320, 236215).percent())
        assertEquals("1.7", Fraction(5, 3).oneDecimal())
    }
}
