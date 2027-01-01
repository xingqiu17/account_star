package com.asterfall.accountbook

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.LedgerTotals
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.usecase.ledger.ExpenseSearch
import com.asterfall.accountbook.domain.usecase.ledger.MonthlyLedger
import com.asterfall.accountbook.feature.ledger.LedgerList
import com.asterfall.accountbook.feature.ledger.LedgerRowActions
import com.asterfall.accountbook.feature.ledger.MonthFeed
import com.asterfall.accountbook.feature.search.Matches
import com.asterfall.accountbook.feature.search.SearchFeed
import com.asterfall.accountbook.ui.theme.AccountBookTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class GroupedRowsTest(private val search: Boolean) {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val date = LocalDate.parse("2025-01-10")
    private val category = Category(1, TransactionType.EXPENSE, "测试", "meal", true, true)
    private val idle = LoadState.NotLoading(true)
    private val states = LoadStates(idle, idle, idle)
    private val pages = MutableStateFlow(PagingData.empty<Transaction>(states))
    private var clicked = 0L
    private var removed = 0L

    @Test
    fun firstHistoryThenShrinkReplaceAndClear() {
        show(pages)
        val label = if (search) R.string.no_matches else R.string.empty_month
        val empty = hasText(context.getString(label))
        await(empty)
        val history = (1L..40L).map { row(it).copy(date = date.minusDays(it / 10)) }
        pages.value = PagingData.from(history, states)
        await(detail(1))
        compose.onNode(hasScrollAction()).performScrollToKey(history.last().id)
        compose.onNode(detail(history.last().id)).assertIsDisplayed()

        pages.value = PagingData.from(listOf(row(1)), states)
        await(detail(1))
        compose.onNode(detail(history.last().id)).assertDoesNotExist()
        pages.value = PagingData.from(listOf(row(2)), states)
        await(detail(2))
        compose.onNode(detail(1)).assertDoesNotExist()
        compose.onNode(hasScrollAction()).performScrollToKey(2L)
        compose.onNode(detail(2)).performClick()
        compose.runOnIdle { assertEquals(2L, clicked) }

        pages.value = PagingData.empty(states)
        await(empty)
        compose.onNode(detail(2)).assertDoesNotExist()
    }

    @Test
    fun draggingDetailScrollsWithoutEditingThenTapOpensCorrectRow() {
        show(pages)
        pages.value = PagingData.from((1L..40L).map(::row), states)
        await(detail(1))
        val list = compose.onNode(hasScrollAction())
        list.performScrollToKey(40L)
        val last = compose.onNode(detail(40))
        val before = last.fetchSemanticsNode().boundsInRoot.top
        last.performTouchInput { swipeDown() }
        compose.waitForIdle()
        val end = compose.onAllNodes(detail(40)).fetchSemanticsNodes().singleOrNull()
        assertTrue(end == null || end.boundsInRoot.isEmpty || end.boundsInRoot.top > before)
        compose.runOnIdle {
            assertEquals(0L, clicked)
            assertEquals(0L, removed)
        }
        compose.onNode(hasText(context.getString(R.string.delete_entry))).assertDoesNotExist()
        list.performScrollToKey(40L)
        last.performTouchInput { click() }
        compose.runOnIdle { assertEquals(40L, clicked) }
    }

    @Test
    fun onlyLedgerDetailsOfferLongPressDeletion() {
        show(pages)
        pages.value = PagingData.from(listOf(row(1)), states)
        await(detail(1))
        val action = hasText(context.getString(R.string.delete_entry))
        val item = compose.onNode(detail(1))
        if (search) {
            item.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        } else {
            item.performTouchInput { longClick() }
            await(action)
            compose.runOnIdle {
                assertEquals(0L, clicked)
                assertEquals(0L, removed)
            }
            compose.onNode(action).performTouchInput { click() }
            compose.runOnIdle { assertEquals(1L, removed) }
        }
    }

    @Test
    fun sameDayPrefetchKeepsOneFullSubtotal() {
        val append = CompletableDeferred<Unit>()
        val config = PagingConfig(
            pageSize = 2,
            initialLoadSize = 2,
            enablePlaceholders = false,
            prefetchDistance = 1
        )
        val pager = Pager(config) {
            object : PagingSource<Int, Transaction>() {
                override fun getRefreshKey(state: PagingState<Int, Transaction>): Int? = null

                override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Transaction> {
                    if (params.key == null) {
                        return LoadResult.Page(listOf(row(1), row(2)), null, 1)
                    }
                    append.await()
                    return LoadResult.Page(listOf(row(3)), null, null)
                }
            }
        }
        show(pager.flow)
        await(detail(1))
        val subtotal = if (search) {
            context.getString(R.string.expense_day, date.toString(), "3")
        } else {
            context.getString(R.string.day_amount, context.getString(R.string.expense), "3")
        }
        await(hasText(subtotal))
        compose.onNode(hasScrollAction()).performScrollToKey(2L)
        append.complete(Unit)
        await(detail(3))
        compose.onNode(hasText(subtotal)).assertIsDisplayed()
    }

    private fun show(flow: Flow<PagingData<Transaction>>) {
        val totals = LedgerTotals(expenseFen = 300)
        val daily = flowOf(mapOf(date to totals.expenseFen))
        val summary = flowOf(ExpenseSummary(3, totals.expenseFen))
        val month = MonthlyLedger(flow, flowOf(totals), flowOf(mapOf(date to totals)))
        compose.setContent {
            val scope = rememberCoroutineScope()
            AccountBookTheme {
                if (search) {
                    val feed = remember { SearchFeed(ExpenseSearch(flow, summary, daily), scope) }
                    Column { Matches(feed, {}, {}) { clicked = it } }
                } else {
                    val feed = remember { MonthFeed(YearMonth.from(date), month, scope) }
                    val actions = LedgerRowActions({ clicked = it }, { removed = it })
                    LedgerList(feed, date.plusDays(1), actions, {}, {})
                }
            }
        }
    }

    private fun row(id: Long) = Transaction(id, category, "测试$id", Money(100), date, id, id)

    private fun detail(id: Long) = hasContentDescription("，测试$id，", substring = true)

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
        compose.onNode(matcher).assertIsDisplayed()
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "search={0}")
        fun screens() = listOf(false, true)
    }
}
