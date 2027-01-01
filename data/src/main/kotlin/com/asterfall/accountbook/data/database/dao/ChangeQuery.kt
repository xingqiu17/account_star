package com.asterfall.accountbook.data.database.dao

import androidx.room.Embedded
import androidx.sqlite.db.SimpleSQLiteQuery
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.domain.change.EvidenceFilter
import com.asterfall.accountbook.domain.change.ExpenseSpan
import com.asterfall.accountbook.domain.rule.LedgerCalendar

internal data class PeriodRow(
    @Embedded val category: CategoryEntity,
    val period: String,
    val fen: Long,
    val entries: Long
)

internal data class NameRow(
    val categoryId: Long,
    val normalized: String,
    val original: String,
    val period: String,
    val fen: Long,
    val entries: Long
)

internal data class SelectedRow(val id: Long, val day: String, val fen: Long)

internal class ChangeSql(val sql: String, val args: List<Any>) {
    fun query() = SimpleSQLiteQuery(sql, args.toTypedArray())
}

// 区间各自左闭右开。精确同名和排除与普通搜索隔离，同一条件用于聚合和分页。
internal class ChangeQuery(spans: List<ExpenseSpan>, excluded: Set<Long> = emptySet()) {
    private val parameters = mutableListOf<Any>()
    private val where = buildString {
        require(spans.isNotEmpty())
        append(" WHERE c.type='EXPENSE' AND (")
        val available = spans.filter { it.start >= LedgerCalendar.FIRST_DATE }
        if (available.isEmpty()) append("0")
        append(
            available.joinToString(" OR ") {
                parameters.add(it.start.toString())
                parameters.add(it.endExclusive.toString())
                "(t.transaction_date >= ? AND t.transaction_date < ?)"
            }
        )
        append(")")
        if (excluded.isNotEmpty()) append(" AND t.id NOT IN (${ids(excluded)})")
    }

    // 超大集合只展开强类型 Long 的十进制字面值，不分批累加 NOT IN，不插入文本输入。
    private fun ids(values: Set<Long>): String = if (values.size > MAX_BOUND_IDS) {
        values.joinToString(",") { it.toString() }
    } else {
        parameters.addAll(values)
        values.joinToString(",") { "?" }
    }

    fun categories() = ChangeSql(
        "SELECT c.*, substr(t.transaction_date,1,7) period, SUM(t.amount_fen) fen," +
            " COUNT(*) entries" + JOIN + where + " GROUP BY t.category_id,period",
        parameters
    )

    fun names() = ChangeSql(
        """SELECT categoryId, normalized, original, period, SUM(amount_fen) fen, COUNT(*) entries
            FROM (SELECT t.category_id categoryId, t.normalized_name normalized,
                substr(t.transaction_date,1,7) period, t.amount_fen,
                FIRST_VALUE(t.name) OVER (PARTITION BY t.category_id, t.normalized_name
                    ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC) original
                $JOIN $where)
            GROUP BY categoryId, normalized, period""",
        parameters
    )

    fun large(minimum: Long) =
        ChangeSql(ROW_SQL + where + " AND t.amount_fen >= ?", parameters + minimum)

    fun selected(values: Set<Long>) = ChangeSql(
        "SELECT t.id, t.transaction_date day, t.amount_fen fen" + JOIN + where +
            " AND t.id IN (${values.joinToString(",") { it.toString() }})",
        parameters
    )

    fun rows(filter: EvidenceFilter): ChangeSql {
        val args = parameters.toMutableList()
        val conditions = buildString {
            append(" AND (SELECT revision FROM ledger_metadata WHERE id=1)=?")
            args.add(filter.revision)
            filter.evidence?.let { evidence ->
                append(" AND t.category_id=?")
                args.add(evidence.categoryId)
                evidence.normalized?.let {
                    append(" AND t.normalized_name=?")
                    args.add(it)
                }
                evidence.transactionId?.let {
                    append(" AND t.id=?")
                    args.add(it)
                }
            }
        }
        return ChangeSql(ROW_SQL + where + conditions + ORDER, args)
    }

    private companion object {
        const val MAX_BOUND_IDS = 900
        const val JOIN = " FROM transactions t JOIN categories c ON c.id=t.category_id"
        const val ORDER = " ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC"
    }
}
