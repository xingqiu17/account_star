package com.asterfall.accountbook.feature.chart

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.paging.PagingData
import com.asterfall.accountbook.domain.change.AnalysisRequest
import com.asterfall.accountbook.domain.change.AnalyzeExpenses
import com.asterfall.accountbook.domain.change.CategoryChange
import com.asterfall.accountbook.domain.change.ChangeRepository
import com.asterfall.accountbook.domain.change.ChangeSnapshot
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.ExpenseComparison
import com.asterfall.accountbook.domain.change.NameChange
import com.asterfall.accountbook.domain.change.SelectedExpense
import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.CategoryShare
import com.asterfall.accountbook.domain.model.DailyExpense
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.repository.StatisticsRepository
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.MonthRange
import com.asterfall.accountbook.domain.usecase.ledger.ObserveChartsUseCase
import com.asterfall.accountbook.ui.theme.AccountBookTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private object TestBook : LedgerHandle {
    override val invalidation = emptyFlow<AppError>()
}

private object EmptyCharts : StatisticsRepository {
    override fun observeCategoryShare(handle: LedgerHandle, range: MonthRange) =
        flowOf(emptyList<CategoryShare>())
    override fun observeDailyTrend(handle: LedgerHandle, range: MonthRange) =
        flowOf(emptyList<DailyExpense>())
    override fun monthly(handle: LedgerHandle, range: MonthRange) = error("unused")
    override fun daily(handle: LedgerHandle, range: MonthRange) = error("unused")
    override fun observeExpenseSummary(handle: LedgerHandle, filter: ExpenseFilter) =
        error("unused")
    override fun observeSearchDailyTotals(handle: LedgerHandle, filter: ExpenseFilter) =
        error("unused")
}

@Suppress("MagicNumber")
private class TestAnalysis(val day: LocalDate) : ChangeRepository {
    private val category = Category(1, TransactionType.EXPENSE, "餐饮", "meal", true, true)
    private val rows = (1L..6L).map {
        val current = it <= 3
        Transaction(
            it,
            category,
            "合成午饭",
            Money(if (current) 2000 else 1000),
            if (current) day else day.minusMonths(1),
            it,
            it
        )
    }
    override fun revisions(handle: LedgerHandle) = flowOf(1L)
    override suspend fun read(handle: LedgerHandle, request: AnalysisRequest): ChangeSnapshot {
        val excluded = rows.filter { it.id in request.excluded }
        val stats = ExpenseComparison(
            request.window.spans.map { span ->
                val valid = rows.filter { it.date in span && it !in excluded }
                ExpenseSummary(valid.size.toLong(), valid.sumOf { it.amount.fen })
            }
        )
        val names = listOf(NameChange("合成午饭", stats))
        return ChangeSnapshot(
            1,
            listOf(CategoryChange(category, stats, names)),
            emptyList(),
            excluded.associate { it.id to SelectedExpense(it.date, it.amount.fen) }
        )
    }
    override fun pages(handle: LedgerHandle, filter: EvidenceFilter) = flowOf(
        PagingData.from(
            rows.filter { row -> row.id !in filter.excluded && filter.spans.any { row.date in it } }
        )
    )
}

@Suppress("MagicNumber")
class ChangeChartTest {
    @get:Rule
    val compose = createComposeRule()

    private fun await(text: String) {
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun switchOpenEvidenceBackCancelApplyAndSwipe() {
        val date = LocalDate.of(2026, 7, 15)
        val period = ChartPeriod(TestBook, YearMonth.from(date), date)
        val chart = ChartViewModel(ObserveChartsUseCase(EmptyCharts))
        val changes = ChangeViewModel(AnalyzeExpenses(TestAnalysis(date)))
        changes.bind(TestBook, period.month, date)
        compose.setContent {
            AccountBookTheme { ChartScreen(period, {}, changes, {}, chart) }
        }
        compose.onNodeWithText("每日趋势").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(null, changes.report) }
        compose.onNodeWithText("消费变化").performClick()
        await("增加 30 元")
        val list = compose.onNodeWithTag("change-overview")
        list.performScrollToKey("finding-1")
        compose.onNodeWithText("餐饮支出增加 30 元").performClick()
        await("餐饮 · 合成午饭")
        compose.onNodeWithText("返回").performClick()
        list.performScrollToKey("range")
        compose.onNodeWithText("调整账目").performClick()
        await("仅影响本次分析")
        compose.onNode(hasAnyAncestor(isDialog()) and hasText("取消")).performClick()
        compose.runOnIdle { assertTrue(!changes.adjusted) }
        compose.onNodeWithText("调整账目").performClick()
        await("合成午饭")
        compose.onAllNodes(hasAnyAncestor(isDialog()) and hasText("合成午饭"))[0].performClick()
        compose.onNodeWithText("应用").performClick()
        await("已排除 1 笔")
        list.performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithText("消费变化").performClick()
        await("已排除 1 笔")
        compose.onNodeWithText("全部恢复").performClick()
        await("增加 30 元")
    }
}
