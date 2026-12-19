package com.asterfall.accountbook.data.database.dao

import androidx.sqlite.db.SimpleSQLiteQuery
import com.asterfall.accountbook.domain.model.ExpenseFilter
import com.asterfall.accountbook.domain.rule.NameRules

internal class ExpenseFilterQuery(filter: ExpenseFilter) {
    private val args = mutableListOf<Any>()
    private val where = buildString {
        append(" WHERE c.type='EXPENSE'")
        val keyword = NameRules.normalize(filter.keyword)
        if (keyword.isNotEmpty()) {
            append(" AND instr(t.normalized_name, ?) > 0")
            args.add(keyword)
        }
        filter.startDate?.let {
            append(" AND t.transaction_date >= ?")
            args.add(it.toString())
        }
        filter.endDate?.let {
            append(" AND t.transaction_date < ?")
            args.add(it.plusDays(1).toString())
        }
        val ids = filter.categoryIds
        if (ids.size > MAX_IDS) {
            // 预留分页 LIMIT/OFFSET 参数。超大集合按完整十进制 ID 匹配，不依赖 JSON 扩展。
            append(
                " AND t.category_id IN (SELECT id FROM categories WHERE instr(?, ','||id||',')>0)"
            )
            args.add(ids.joinToString(",", prefix = ",", postfix = ","))
        } else if (ids.isNotEmpty()) {
            append(" AND t.category_id IN (${ids.joinToString { "?" }})")
            args.addAll(ids)
        }
    }

    fun rows() = SimpleSQLiteQuery(
        ROW_SQL + where + " ORDER BY t.transaction_date DESC, t.created_at DESC, t.id DESC",
        args.toTypedArray()
    )

    fun summary() = SimpleSQLiteQuery(
        "SELECT COUNT(*) AS count, COALESCE(SUM(t.amount_fen),0) AS totalFen" + JOIN + where,
        args.toTypedArray()
    )

    fun daily() = SimpleSQLiteQuery(
        "SELECT t.transaction_date AS day, SUM(t.amount_fen) AS total, COUNT(*) AS count" +
            JOIN + where + " GROUP BY t.transaction_date",
        args.toTypedArray()
    )

    private companion object {
        const val MAX_IDS = 994
        const val JOIN = " FROM transactions t JOIN categories c ON c.id=t.category_id"
    }
}
