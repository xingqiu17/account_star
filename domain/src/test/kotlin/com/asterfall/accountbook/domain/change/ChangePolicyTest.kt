package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("MagicNumber")
class ChangePolicyTest {
    private val policy = ChangePolicy()

    private fun stats(now: Long, before: Long, count: Long = 3, prior: Long = 3) =
        ExpenseComparison(listOf(ExpenseSummary(count, now), ExpenseSummary(prior, before)))

    @Test
    fun datesRespectMidnightShortMonthsAndLowerBound() {
        val clock = Clock.fixed(Instant.parse("2027-03-30T16:00:00Z"), ZoneOffset.UTC)
        val date = LedgerCalendar(clock).today()
        val march = ChangeWindow.at(YearMonth.from(date), Baseline.PREVIOUS, date)
        assertEquals(29..31, march.omitted)
        assertEquals(listOf(28, 28), march.spans.map { it.days })
        val leap = ChangeWindow.at(YearMonth.of(2024, 3), Baseline.PREVIOUS, date)
        assertEquals(listOf(31, 29), leap.spans.map { it.days })
        assertEquals(100, stats(3100, 2900).daily(leap).second.rounded())
        val old = sampleReport(emptyList(), Baseline.SIX, date = LedgerCalendar.FIRST_DATE)
        assertEquals(6, old.missing.size)
        assertEquals(YearMonth.of(1999, 12), old.missing.first())
        assertFalse(old.comparable)
    }

    @Test
    fun exactDecompositionSurvivesRisingFrequencyAndFallingAverage() {
        val change = stats(120000, 80000, 50, 40)
        val effects = change.effects()!!
        assertEquals(22000, effects.frequency.rounded())
        assertEquals(18000, effects.average.rounded())
        assertEquals(0, change.delta.compareTo(effects.frequency + effects.average))
        assertEquals(ChangeRule.COUNT, policy.pattern(change))
        assertEquals(ChangeRule.AVERAGE, policy.pattern(stats(150000, 80000, 50, 40)))
        val falling = stats(90000, 80000, 50, 40)
        assertEquals(10000, falling.delta.rounded())
        assertEquals(-9000, falling.effects()!!.average.rounded())
        assertEquals(ChangeRule.COUNT, policy.pattern(falling))
    }

    @Test
    fun crossProductsAndTinyFractionsNeverRoundBeforeComparison() {
        val huge = Long.MAX_VALUE
        val row = stats(huge, huge - 1, huge - 1, huge)
        val effects = row.effects()!!
        assertEquals(0, (effects.frequency + effects.average).compareTo(row.delta))
        assertEquals(1, row.delta.rounded())
        val tiny =
            ExpenseComparison(
                listOf(emptyExpense, ExpenseSummary(1, 1), emptyExpense, emptyExpense)
            )
        assertEquals(0, tiny.delta.rounded())
        assertEquals(-1, tiny.delta.sign)
        assertNull(tiny.effects())
        assertNull(emptyExpense.perEntry)
    }

    @Test
    fun thresholdAndDominanceIncludeBoundariesAndAllSameDirectionNames() {
        assertEquals(2000, policy.threshold(stats(199999, 10000)).ceiling())
        assertEquals(2000, policy.threshold(stats(0, 200000)).ceiling())
        assertEquals(2001, policy.threshold(stats(200001, 0)).ceiling())
        fun dominant(fen: Long, name: String = "早餐") = policy.dominates(
            NameChange(name, stats(fen, 0)),
            Fraction(5000),
            Fraction(2000)
        )
        assertFalse(dominant(2999))
        assertTrue(dominant(3000))
        assertTrue(dominant(3001))
        assertFalse(dominant(4000, "微信支付"))
        assertFalse(dominant(4000, "支付宝支出"))
        assertFalse(dominant(4000, "银行卡支出"))
    }

    @Test
    fun sampleSizesCountsAndAverageThresholds() {
        assertNull(policy.pattern(stats(6000, 2000, 6, 2)))
        assertNull(policy.pattern(stats(12000, 11000, 12, 11)))
        assertNull(policy.pattern(stats(13000, 11000, 13, 11)))
        assertEquals(ChangeRule.COUNT, policy.pattern(stats(12000, 10000, 12, 10)))
        assertEquals(ChangeRule.COUNT, policy.pattern(stats(11000, 9000, 11, 9)))
        assertNull(policy.pattern(stats(4399, 3000, 4, 3)))
        assertEquals(ChangeRule.AVERAGE, policy.pattern(stats(4400, 3000, 4, 3)))
        assertEquals(ChangeRule.AVERAGE, policy.pattern(stats(4401, 3000, 4, 3)))
        assertEquals(ChangeRule.AVERAGE, policy.pattern(stats(3001, 3000)))
        assertEquals(10000, policy.largeMinimum(49999))
        assertEquals(10000, policy.largeMinimum(50000))
        assertEquals(10001, policy.largeMinimum(50001))
    }

    @Test
    fun frequentAndUnclassifiedAreBounded() {
        fun frequent(count: Long, fen: Long) =
            policy.frequent(NameChange("早餐", stats(fen, 0, count)))
        assertFalse(frequent(7, 10000))
        assertFalse(frequent(8, 9999))
        assertTrue(frequent(8, 10000))
        assertTrue(frequent(9, 10001))
        assertTrue(frequent(8, 23999))
        assertTrue(frequent(8, 24000))
        assertFalse(frequent(8, 24001))
        val all = ExpenseSummary(3, 10000)
        assertFalse(policy.uncertain(ExpenseSummary(1, 1999), all))
        assertTrue(policy.uncertain(ExpenseSummary(1, 2000), all))
        assertTrue(policy.uncertain(ExpenseSummary(1, 2001), all))
    }

    @Test
    fun grossChangesReserveTheOppositeDirectionEvenAtNetZero() {
        fun result(vararg diffs: Long) = sampleReport(
            diffs.flatMapIndexed { i, d ->
                val id = i + 1L
                (1..3).flatMap { j ->
                    val base = id * 100 + j
                    listOf(
                        expense(base, 6, id, 60000),
                        expense(base + 10, 7, id, 60000 + if (j == 1) d else 0)
                    )
                }
            }
        )
        val mixed = result(70000, 30000, 1000, -12000, -25000)
        assertEquals(101000, mixed.increases.rounded())
        assertEquals(37000, mixed.decreases.rounded())
        assertEquals(64000, mixed.total.delta.rounded())
        assertEquals(listOf(1L, 5L, 2L), mixed.findings.map { it.group.category.id })
        val zero = result(50000, -50000)
        assertEquals(0, zero.total.delta.sign)
        assertEquals(2, zero.findings.size)
        assertTrue(result(100, 500).findings.isEmpty())
    }

    @Test
    fun largeRecordIsNeverAutomaticallyRemovedAndRepeatedNameIsDemoted() {
        val rows = listOf(
            expense(1, 6, 1, 20000),
            expense(2, 6, 2, 80000),
            expense(3, 6, 2, 94000),
            expense(4, 7, 1, 69900, "耳机"),
            expense(5, 7, 1, 20100),
            expense(6, 7, 2, 80000),
            expense(7, 7, 2, 94000)
        )
        val result = sampleReport(rows)
        assertEquals(264000, result.total.current.totalFen)
        assertEquals(ChangeRule.LARGE, result.findings.single().rule)
        assertEquals(4L, result.findings.single().evidence.transactionId)
        val adjusted = sampleReport(rows, removed = setOf(4L))
        assertEquals(194100, adjusted.total.current.totalFen)
        assertEquals(20100, adjusted.categories.first().stats.current.totalFen)
        assertTrue(adjusted.findings.isEmpty())
        assertEquals(264000, sampleReport(rows).total.current.totalFen)
        assertEquals(
            ChangeRule.NAME,
            sampleReport(rows + expense(8, 6, 1, 1, "耳机")).findings.single().rule
        )
    }

    @Test
    fun oneSidedCategoriesTiesPlaceholdersAndFrequentSupplement() {
        val base = (1L..8L).flatMap {
            listOf(expense(it, 6, 3, 1300), expense(it + 10, 7, 3, 1400))
        }
        fun change(fen: Long) = sampleReport(base + expense(22, 7, 1, fen, "微信支付"))
        assertTrue(change(1999).findings.isEmpty())
        assertEquals(
            listOf(ChangeRule.ONE_SIDE, ChangeRule.FREQUENT),
            change(2000).findings.map {
                it.rule
            }
        )
        assertEquals(ChangeRule.ONE_SIDE, change(2001).findings.first().rule)
        val tied = sampleReport(base + expense(23, 7, 2, 2000) + expense(24, 7, 1, 2000))
        assertEquals(listOf(1L, 2L, 3L), tied.findings.map { it.group.category.id })
        assertTrue(tied.findings.first().group.stats.singleSide)
    }

    @Test
    fun smallNamesAreIncludedInTheDirectionalDenominator() {
        val before = listOf(
            expense(1, 6, 1, 3000, "A"),
            expense(2, 6, 1, 2700, "B"),
            expense(3, 6, 1, 2400, "C")
        )
        fun result(extra: Long) = sampleReport(
            before + listOf(
                expense(4, 7, 1, 6000, "A"),
                expense(5, 7, 1, 3700, "B"),
                expense(6, 7, 1, 100, "C"),
                expense(7, 7, 1, extra, "D")
            )
        )
        assertEquals(ChangeRule.NAME, result(999).findings.single().rule)
        assertEquals(ChangeRule.NAME, result(1000).findings.single().rule)
        assertEquals(ChangeRule.CATEGORY, result(1001).findings.single().rule)
        val stats = result(1000).categories.single().names.map { it.stats }
        assertEquals(5000, stats.movement(1).rounded())
        assertEquals(2300, stats.movement(-1).rounded())
    }

    @Test
    fun undefinedParticipatesOnBothSidesButIsNeverAnExplanation() {
        val rows = (1L..3L).flatMap {
            listOf(expense(it, 6, 1, 1000), expense(it + 3, 7, 1, 5000))
        }.map { it.copy(category = it.category.copy(iconKey = "undefined", isEnabled = false)) }
        val result = sampleReport(rows)
        assertTrue(result.caution)
        assertEquals(ExpenseSummary(3, 15000), result.undefined!!.current)
        assertEquals(ExpenseSummary(3, 3000), result.undefined.prior)
        assertEquals(12000, result.total.delta.rounded())
        assertTrue(result.findings.isEmpty())
    }

    @Test
    fun singleRecordFloorAndShareBothApplyWithStableIdTies() {
        fun result(fen: Long, total: Long) = sampleReport(
            listOf(
                expense(1, 6, 1, 1000),
                expense(2, 6, 2, 20000),
                expense(3, 6, 2, 10000),
                expense(9, 7, 1, fen, "A"),
                expense(8, 7, 1, fen, "A"),
                expense(7, 7, 2, total - fen * 2)
            )
        ).findings.single { it.group.category.id == 1L }
        assertEquals(ChangeRule.NAME, result(9999, 49000).rule)
        assertEquals(ChangeRule.LARGE, result(10000, 50000).rule)
        assertEquals(8L, result(10001, 50000).record!!.id)
        assertEquals(ChangeRule.NAME, result(10000, 50001).rule)
    }

    @Test
    fun exactGroupedNamesUseLatestOriginalWithoutCrossingCategories() {
        val result = sampleReport(
            listOf(
                expense(1, 6, 1, 100, "KFC"),
                expense(2, 7, 1, 100, "KFC"),
                expense(3, 7, 1, 100, " kfc "),
                expense(4, 7, 2, 100, "KFC"),
                expense(5, 7, 1, 100, "地铁"),
                expense(6, 7, 1, 100, "地铁站便利店")
            )
        )
        val names = result.categories.first().names
        assertEquals(3, names.size)
        val kfc = names.single { it.normalized == "kfc" }
        assertEquals(" kfc ", kfc.name)
        assertEquals(2, kfc.stats.current.count)
        assertEquals(1, names.single { it.normalized == "地铁" }.stats.current.count)
    }
}
