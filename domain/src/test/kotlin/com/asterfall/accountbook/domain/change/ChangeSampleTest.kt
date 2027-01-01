package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.NameRules
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("MagicNumber")
private data class Seed(
    val day: Int,
    val category: String,
    val name: String,
    val fen: Int,
    val income: Int = 0
)

@Suppress("MagicNumber", "LongParameterList")
internal fun expense(
    id: Long,
    month: Int,
    category: Long,
    fen: Long,
    name: String = "测试",
    day: Int = 10
) = Transaction(
    id,
    Category(category, TransactionType.EXPENSE, category.toString(), "food", false, true),
    name,
    Money(fen),
    LocalDate.of(2026, month, day),
    id,
    id
)

@Suppress("MagicNumber")
internal fun sampleReport(
    rows: List<Transaction>,
    mode: Baseline = Baseline.PREVIOUS,
    removed: Set<Long> = emptySet(),
    date: LocalDate = LocalDate.of(2026, 7, 15)
): ChangeReport {
    val window = ChangeWindow.at(YearMonth.from(date), mode, date)
    val valid = rows.filter { row -> window.spans.any { row.date in it } }
    val excluded = valid.filter { it.id in removed }.associate {
        it.id to
            SelectedExpense(it.date, it.amount.fen)
    }
    val included = valid.filterNot { it.id in removed }.sortedWith(
        compareByDescending<Transaction> {
            it.date
        }.thenByDescending { it.createdAt }.thenByDescending { it.id }
    )
    fun stats(group: List<Transaction>) = ExpenseComparison(
        window.spans.map { span ->
            val items = group.filter { it.date in span }
            ExpenseSummary(items.size.toLong(), items.sumOf { it.amount.fen })
        }
    )
    val categories = included.groupBy { it.category }.map { (category, entries) ->
        val names = entries.groupBy { NameRules.normalize(it.name) }.values.map {
            NameChange(it.first().name, stats(it))
        }
        CategoryChange(category, stats(entries), names)
    }
    val snapshot =
        ChangeSnapshot(1, categories, included.filter { it.date in window.current }, excluded)
    return ChangeReport(window, snapshot, excluded)
}

@Suppress("MagicNumber")
class ChangeSampleTest {
    private fun preview(): Pair<List<String>, ChangeReport> {
        val seed = listOf(
            Seed(29, "餐饮", "燕麦拿铁", 1850),
            Seed(29, "交通", "地铁", 450),
            Seed(29, "购物", "帆布手提袋", 8900),
            Seed(28, "兼职", "设计稿酬", 60000, 1),
            Seed(28, "餐饮", "番茄牛腩饭", 2680),
            Seed(28, "书籍", "山茶文具店", 3280),
            Seed(27, "水果", "砂糖橘", 1650),
            Seed(27, "娱乐", "周末电影", 4500),
            Seed(26, "餐饮", "朋友聚餐", 18600),
            Seed(25, "购物", "羊毛围巾", 16800),
            Seed(24, "交通", "高铁票", 23150),
            Seed(23, "餐饮", "燕麦拿铁", 1850),
            Seed(22, "日用", "洗衣液", 2990),
            Seed(21, "餐饮", "寿喜锅", 10800),
            Seed(19, "交通", "地铁", 400),
            Seed(18, "餐饮", "番茄牛腩饭", 2680),
            Seed(16, "娱乐", "音乐会", 28000),
            Seed(15, "书籍", "设计心理学", 5690),
            Seed(14, "餐饮", "早午餐", 7300),
            Seed(13, "购物", "台灯", 13900),
            Seed(11, "餐饮", "火锅", 17600),
            Seed(10, "工资", "十二月工资", 520000, 1),
            Seed(8, "交通", "高铁票", 23150),
            Seed(7, "运动", "游泳月卡", 20000),
            Seed(5, "餐饮", "日式定食", 5200),
            Seed(4, "日用", "超市采购", 10865),
            Seed(3, "餐饮", "烤肉", 13500),
            Seed(2, "购物", "运动鞋", 36900),
            Seed(1, "餐饮", "燕麦拿铁", 1850)
        )
        val categories = seed.map { it.category }.distinct()
        val rows = listOf(12, 11).flatMap { month ->
            seed.filterIndexed { index, _ ->
                month == 12 || index % month != 0
            }.mapIndexedNotNull { i, s ->
                val fen = (s.fen * month + 6) / 12
                if (s.income != 0) {
                    null
                } else {
                    expense(
                        month * 100L - i,
                        month,
                        categories.indexOf(s.category) + 1L,
                        fen.toLong(),
                        s.name,
                        s.day
                    )
                }
            }
        }
        val report = sampleReport(rows, date = LocalDate.of(2026, 12, 29))
        return categories to report
    }

    @Test
    fun previewKeepsOriginalIndexesAndRoundsBeforeRemovingIncome() {
        val (categories, report) = preview()
        assertEquals(ExpenseSummary(24, 236215), report.total.prior)
        assertEquals(ExpenseSummary(27, 284535), report.total.current)
        assertEquals(48320, report.total.delta.rounded())
        assertEquals("20.5", (report.total.rate!! * Fraction(100)).decimal(1).toPlainString())
        assertEquals(2846, report.threshold.ceiling())
        assertEquals(
            listOf("交通", "餐饮", "购物"),
            report.findings.map {
                categories[it.group.category.id.toInt() - 1]
            }
        )
        assertEquals(
            listOf(ChangeRule.NAME, ChangeRule.COUNT, ChangeRule.AVERAGE),
            report.findings.map {
                it.rule
            }
        )
        assertEquals(
            listOf(25149L, 10383L, 6375L),
            report.findings.map {
                it.group.stats.delta.rounded()
            }
        )
        val train = report.findings.first()
        assertEquals("高铁票", train.evidence.normalized)
        assertEquals(ExpenseSummary(1, 21221), train.name!!.stats.prior)
        assertEquals(ExpenseSummary(2, 46300), train.name.stats.current)
        assertEquals(25079, train.impact.rounded())
        assertEquals(
            listOf(8170L, 17531L),
            report.findings.drop(1).map {
                it.group.stats.prior.perEntry!!.rounded()
            }
        )
        assertEquals(
            listOf(7628L, 19125L),
            report.findings.drop(1).map {
                it.group.stats.current.perEntry!!.rounded()
            }
        )
        assertEquals(
            2708,
            report.categories.first {
                categories[it.category.id.toInt() - 1] == "娱乐"
            }.stats.delta.rounded()
        )
    }

    @Test
    fun threeModesAndExclusionsKeepTheOriginalDivisor() {
        val rows = (1L..6).map { expense(it, it.toInt(), 1, it * 10000) } + listOf(
            expense(7, 7, 1, 30000),
            expense(8, 7, 1, 40000),
            expense(9, 6, 2, 99900, day = 20)
        )
        val results = Baseline.entries.map { sampleReport(rows, it) }
        assertEquals(listOf(10000L, 20000L, 35000L), results.map { it.total.delta.rounded() })
        assertTrue(results.all { it.findings.isEmpty() && it.sparse })
        fun excluding(vararg ids: Long) = sampleReport(rows, Baseline.THREE, ids.toSet())
        assertEquals(-20000, excluding(8).total.delta.rounded())
        assertEquals(0, excluding(8, 6).total.delta.sign)
        assertEquals(30000, excluding(8, 6).total.baseline.rounded())
        assertEquals(20000, excluding().total.delta.rounded())
        assertTrue(excluding(7, 8).comparable)
        assertNull(excluding(4, 5, 6).total.rate)
        assertTrue(excluding(4, 5, 6).comparable)
        val missing = sampleReport(rows.filterNot { it.id == 5L }, Baseline.THREE)
        assertEquals(listOf(YearMonth.of(2026, 5)), missing.missing)
        assertFalse(missing.comparable)
        assertFalse(sampleReport(emptyList()).hasCurrent)
    }

    @Test
    fun weightedMeansAndMissingCategoryAreDifferentFromMissingMonth() {
        val rows = listOf(
            expense(1, 4, 1, 6000),
            expense(2, 5, 2, 6000),
            expense(3, 5, 2, 6000),
            expense(4, 6, 1, 10000),
            expense(5, 6, 1, 10000),
            expense(6, 6, 1, 10000),
            expense(7, 7, 1, 10000)
        )
        val result = sampleReport(rows, Baseline.THREE)
        assertEquals(16000, result.total.baseline.rounded())
        assertEquals(2, result.total.baselineCount.rounded())
        assertEquals(8000, result.total.prior.perEntry!!.rounded())
        assertEquals(
            12000,
            result.categories.first {
                it.category.id == 1L
            }.stats.baseline.rounded()
        )
        assertTrue(result.comparable)
    }
}
