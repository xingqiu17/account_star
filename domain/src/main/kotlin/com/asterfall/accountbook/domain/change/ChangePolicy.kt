package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.model.ExpenseSummary
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories

class ChangePolicy {
    val maximum = 3
    val minimumCount = 3L
    private val floor = Fraction(2_000)
    private val share = Fraction(1, 100)
    private val dominance = Fraction(60, 100)
    private val countGap = Fraction(2)
    private val countRate = Fraction(20, 100)
    private val averageRate = Fraction(10, 100)
    private val largeFloor = Fraction(10_000)
    private val largeShare = Fraction(20, 100)
    private val frequentCount = 8L
    private val smallAverage = Fraction(3_000)
    private val frequentTotal = 10_000L
    private val cautionRate = Fraction(20, 100)

    fun threshold(total: ExpenseComparison) =
        maxOf(floor, maxOf(Fraction(total.current.totalFen), total.baseline) * share)

    fun largeMinimum(currentFen: Long) =
        maxOf(largeFloor, Fraction(currentFen) * largeShare).ceiling()

    fun uncertain(part: ExpenseSummary, side: ExpenseSummary) =
        side.totalFen > 0 && Fraction(part.totalFen, side.totalFen) >= cautionRate

    fun dominates(name: NameChange, movement: Fraction, threshold: Fraction) =
        name.normalized !in placeholders && name.stats.delta.abs() >= threshold &&
            name.stats.delta.abs() >= movement * dominance

    fun frequent(name: NameChange): Boolean {
        val stats = name.stats.current
        return stats.count >= frequentCount && stats.totalFen >= frequentTotal &&
            requireNotNull(stats.perEntry) <= smallAverage && name.normalized !in placeholders
    }

    fun pattern(stats: ExpenseComparison): ChangeRule? {
        val before = stats.baselineCount
        if (stats.current.count < minimumCount || before < Fraction(minimumCount)) return null
        val gap = stats.countDelta.abs()
        val count = gap >= countGap && gap >= before * countRate
        val p = requireNotNull(stats.current.perEntry)
        val q = requireNotNull(stats.prior.perEntry)
        val average = (p - q).abs() >= q * averageRate || (gap.sign == 0 && p.compareTo(q) != 0)
        return choose(stats, count, average)
    }

    private fun choose(stats: ExpenseComparison, count: Boolean, average: Boolean): ChangeRule? {
        if (count && average) {
            val effects = requireNotNull(stats.effects())
            if (effects.frequency.abs() < effects.average.abs()) return ChangeRule.AVERAGE
        }
        return when {
            count -> ChangeRule.COUNT
            average -> ChangeRule.AVERAGE
            else -> null
        }
    }

    private companion object {
        val placeholders = setOf("微信支付", "微信支出", "支付宝支出", "银行卡支出", "未定义", "未知") +
            BankCatalog.presets.map { it.shortName + "卡支出" }
    }
}

val nameOrder = compareByDescending<NameChange> { it.stats.delta.abs() }
    .thenBy { it.normalized }
private val recordOrder = compareByDescending<Transaction> { it.amount.fen }
    .thenBy { NameRules.normalize(it.name) }.thenBy { it.id }

internal fun selectFindings(report: ChangeReport): List<Finding> {
    val eligible = report.categories.filterNot { SystemCategories.isSystemHidden(it.category) }
    val major = eligible.filter { it.stats.delta.abs() >= report.threshold }
    val first = major.firstOrNull() ?: return emptyList()
    val opposite = major.firstOrNull { it.stats.delta.sign != first.stats.delta.sign }
    val groups = (listOfNotNull(first, opposite) + major).distinctBy { it.category.id }
        .take(report.policy.maximum)
    val selected = groups.map { explain(report, it) }
    return if (selected.size == report.policy.maximum) {
        selected
    } else {
        supplement(report, eligible, groups, selected)
    }
}

private fun supplement(
    report: ChangeReport,
    eligible: List<CategoryChange>,
    groups: List<CategoryChange>,
    selected: List<Finding>
): List<Finding> {
    val extras = eligible.filterNot { it in groups }.mapNotNull { group ->
        val name = group.names.filter(report.policy::frequent)
            .minWithOrNull(
                compareByDescending<NameChange> {
                    it.stats.delta
                }.thenBy { it.normalized }
            )
        name?.let { Finding(ChangeRule.FREQUENT, group, it) }
    }.sortedWith(
        compareByDescending<Finding> { it.impact }.thenBy { it.group.category.id }
            .thenBy { it.name?.normalized }
    )
    return (selected + extras).take(report.policy.maximum)
}

private fun explain(report: ChangeReport, group: CategoryChange): Finding {
    val stats = group.stats
    val policy = report.policy
    val movement = group.names.map { it.stats }.movement(stats.delta.sign)
    val name = group.names.asSequence().filter { it.stats.delta.sign == stats.delta.sign }
        .filter { policy.dominates(it, movement, report.threshold) }.minWithOrNull(nameOrder)
    val minimum = policy.largeMinimum(report.total.current.totalFen)
    val large = report.snapshot.large.filter {
        stats.delta.sign > 0 && it.category.id == group.category.id && it.amount.fen >= minimum
    }.sortedWith(recordOrder)
    val newRecord = large.firstOrNull { row ->
        val key = NameRules.normalize(row.name)
        group.names.find { it.normalized == key }?.stats?.monthly?.drop(1)?.all { it.count > 0 } !=
            true
    }
    val pattern = policy.pattern(stats)
    return when {
        newRecord != null -> Finding(ChangeRule.LARGE, group, record = newRecord)
        name != null -> Finding(ChangeRule.NAME, group, name)
        stats.singleSide -> Finding(ChangeRule.ONE_SIDE, group)
        pattern != null -> Finding(pattern, group)
        large.isNotEmpty() -> Finding(ChangeRule.LARGE, group, record = large.first())
        else -> Finding(ChangeRule.CATEGORY, group)
    }
}
