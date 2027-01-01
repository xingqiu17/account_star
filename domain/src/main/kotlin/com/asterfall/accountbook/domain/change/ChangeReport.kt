package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.Transaction
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.time.LocalDate
import java.time.YearMonth

data class SelectedExpense(val date: LocalDate, val fen: Long)

class NameChange(val name: String, val stats: ExpenseComparison) {
    val normalized = NameRules.normalize(name)
}

class CategoryChange(
    val category: Category,
    val stats: ExpenseComparison,
    val names: List<NameChange>
)

data class Evidence(
    val categoryId: Long,
    val normalized: String? = null,
    val transactionId: Long? = null
)

enum class ChangeRule { CATEGORY, NAME, COUNT, AVERAGE, LARGE, ONE_SIDE, FREQUENT }

class Finding(
    val rule: ChangeRule,
    val group: CategoryChange,
    val name: NameChange? = null,
    val record: Transaction? = null
) {
    val evidence = Evidence(group.category.id, name?.normalized, record?.id)
    val direction = group.stats.delta.sign
    val impact = when (rule) {
        ChangeRule.COUNT -> requireNotNull(group.stats.effects()).frequency
        ChangeRule.AVERAGE -> requireNotNull(group.stats.effects()).average
        ChangeRule.LARGE -> Fraction(requireNotNull(record).amount.fen)
        else -> (name?.stats ?: group.stats).delta
    }
}

class ChangeSnapshot(
    val revision: Long,
    val categories: List<CategoryChange>,
    val large: List<Transaction>,
    val selected: Map<Long, SelectedExpense>
)

class ChangeReport(
    val window: ChangeWindow,
    val snapshot: ChangeSnapshot,
    val excluded: Map<Long, SelectedExpense>,
    val policy: ChangePolicy = ChangePolicy()
) {
    val categories = snapshot.categories.sortedWith(
        compareByDescending<CategoryChange> { it.stats.delta.abs() }.thenBy { it.category.id }
    )
    val ranking = listOf(1, -1, 0).associateWith { sign ->
        categories.filter { it.stats.delta.sign == sign }
    }
    val total = ExpenseComparison(
        window.spans.indices.map { index ->
            categories.fold(emptyExpense) { sum, row -> sum + row.stats.monthly[index] }
        }
    )
    private val removedMonths = excluded.values.mapTo(mutableSetOf()) {
        YearMonth.from(it.date)
    }
    private fun covered(index: Int) = window.spans[index].let {
        it.start >= LedgerCalendar.FIRST_DATE &&
            (total.monthly[index].count > 0 || it.month in removedMonths)
    }

    val missing = window.spans.indices.drop(1).filterNot(::covered).map { window.spans[it].month }
    val hasCurrent = covered(0)
    val comparable = hasCurrent && missing.isEmpty()
    val sparse = minOf(total.current.count, total.prior.count) < policy.minimumCount
    val threshold = policy.threshold(total)
    val increases = categories.map { it.stats }.movement(1)
    val decreases = categories.map { it.stats }.movement(-1)
    val undefined = categories.find {
        SystemCategories.isSystemHidden(it.category)
    }?.stats
    val caution = undefined?.let {
        policy.uncertain(it.current, total.current) || policy.uncertain(it.prior, total.prior)
    } == true
    val findings = if (comparable && !sparse) selectFindings(this) else emptyList()
}
