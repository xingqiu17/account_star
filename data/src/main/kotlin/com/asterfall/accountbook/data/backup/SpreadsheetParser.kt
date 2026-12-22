package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.SpreadsheetIssueReason
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.AmountRules
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal typealias CategoryIndex = Map<Pair<TransactionType, String>, Long>
internal data class SheetEntry(
    val type: TransactionType,
    val categoryId: Long,
    val name: String,
    val amount: Long,
    val date: String
)

private const val HEADER_LIMIT = 30
private val closed = listOf("交易关闭", "已关闭", "已全额退款", "退款失败")
private val expenses = setOf("支出", "消费", "付款", "转出", "out", "expense", "debit")
private val incomes = setOf("收入", "收款", "入账", "退款", "in", "income", "credit")
private val neutralCategories = setOf("转账", "内部转账", "不计收支", "中性交易")
private val neutral = neutralCategories + setOf("other", "/", "-")
private val breaks = Regex("[\\r\\n\\t]+")
private val currencyPrefix = Regex("^([+-]?)(?:[¥￥]|RMB|CNY)", RegexOption.IGNORE_CASE)
private val currencySuffix = Regex("(?:元|RMB|CNY)$", RegexOption.IGNORE_CASE)
private val groupedAmount = Regex("""[0-9]{1,3}(?:,[0-9]{3})++(?:\.[0-9]{0,2})?""")
private val serial = Regex("[0-9]{1,7}(?:\\.[0-9]+)?")
private val epoch1900 = LocalDate.of(1899, 12, 30)
private val epoch1904 = LocalDate.of(1904, 1, 1)
private val format = DateTimeFormatter.ofPattern(
    "uuuu-M-d",
    Locale.ROOT
).withResolverStyle(ResolverStyle.STRICT)
private val datePattern =
    Regex("""\d{4}(?:-\d{1,2}-\d{1,2}|([/.])\d{1,2}\1\d{1,2}|年\d{1,2}月\d{1,2}日)""")
private val time = Regex("[ T](?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d(?:\\.\\d+)?)?Z?$")

private fun String.asDate(date1904: Boolean): LocalDate? = if (serial.matches(this)) {
    (if (date1904) epoch1904 else epoch1900).plusDays(substringBefore('.').toLong())
} else {
    replace(time, "").takeIf(datePattern::matches)?.let { date ->
        val value = date.replace('/', '-').replace('.', '-')
            .replace('年', '-').replace('月', '-').removeSuffix("日")
        runCatching { LocalDate.parse(value, format) }.getOrNull()
    }
}

private class Columns(cells: Map<Int, String>) {
    private val headers = cells.entries.associate { it.value.trim().lowercase() to it.key }
    private fun find(vararg names: String) = names.firstNotNullOfOrNull(headers::get) ?: -1
    val date = find(
        "交易日期",
        "日期",
        "交易时间",
        "消费日期",
        "记账时间",
        "date",
        "time",
        "transaction date",
        "transaction time",
        "datetime"
    )
    val amount = find("金额（元）", "金额(元)", "金额", "amount", "amount (cny)", "amount (yuan)")
    val type = find("收支类型", "收支", "收/支", "类型", "type", "income/expense", "direction")
    val category = find("类别", "分类", "消费类别", "交易分类", "交易类型", "category", "transaction type")
    val name = find("名称", "商品", "商品说明", "name", "product", "description", "备注", "note", "remark")
    val merchant = find("交易对方", "商户", "merchant", "counterparty")
    val status = find("交易状态", "当前状态", "status", "transaction status")
}

private fun direction(value: String, amount: String, hasType: Boolean): TransactionType? = when {
    value in expenses -> TransactionType.EXPENSE
    value in incomes -> TransactionType.INCOME
    hasType -> null
    amount.startsWith('-') -> TransactionType.EXPENSE
    else -> TransactionType.INCOME
}

private fun String.cleanAmount(): String {
    val body = replace(currencySuffix, "").trimEnd()
    val prefix = currencyPrefix.find(body)
    val signed = if (prefix == null) {
        body
    } else {
        prefix.groupValues[1] + body.drop(prefix.value.length).trimStart()
    }
    val number = if (signed.startsWith('-') || signed.startsWith('+')) signed.drop(1) else signed
    return when {
        signed.any(Char::isWhitespace) -> ""
        ',' !in signed -> signed
        groupedAmount.matches(number) -> signed.replace(",", "")
        else -> ""
    }
}

private fun String.cleaned() = replace(breaks, " ").takeUnless {
    NameRules.suggestion(it) == "/"
}.orEmpty()

internal class SpreadsheetParser(
    private val today: LocalDate,
    private val categories: CategoryIndex,
    private val stage: SpreadsheetStage
) {
    private var columns: Columns? = null

    fun row(number: Int, cells: Map<Int, String>, date1904: Boolean) {
        if (cells.values.all(String::isBlank)) return
        val header = columns
        if (header == null) {
            require(number <= HEADER_LIMIT)
            columns = Columns(cells).takeIf { it.date >= 0 && it.amount >= 0 }
        } else {
            header.validate(cells, date1904)?.let { stage.skip(number, it) }
        }
    }

    fun finish() = require(columns != null)

    private fun Columns.validate(
        cells: Map<Int, String>,
        date1904: Boolean
    ): SpreadsheetIssueReason? {
        fun value(index: Int) = cells[index].orEmpty().trim()
        val label = value(type).lowercase()
        val isNeutral = label in neutral || value(category).lowercase() in neutralCategories
        val raw = value(amount).cleanAmount()
        val kind = direction(label, raw, type >= 0)
        val day = value(date).asDate(date1904)?.takeIf { it in LedgerCalendar.FIRST_DATE..today }
        val absolute = if (raw.startsWith('-') || raw.startsWith('+')) raw.drop(1) else raw
        val money = AmountRules.parse(absolute)
        return when {
            closed.any(value(status)::contains) -> SpreadsheetIssueReason.CLOSED
            isNeutral -> SpreadsheetIssueReason.NEUTRAL
            kind == null -> SpreadsheetIssueReason.INVALID_TYPE
            day == null -> SpreadsheetIssueReason.INVALID_DATE
            money !is AppResult.Success -> SpreadsheetIssueReason.INVALID_AMOUNT
            else -> record(cells, kind, day, money.data.fen)
        }
    }

    private fun Columns.record(
        cells: Map<Int, String>,
        kind: TransactionType,
        day: LocalDate,
        fen: Long
    ): SpreadsheetIssueReason? {
        val cat = cells[category].orEmpty().cleaned()
        val title = cells[name].orEmpty().cleaned().ifBlank {
            cells[merchant].orEmpty().cleaned().ifBlank { cat }
        }
        val result = NameRules.entry(title)
        if (result is AppResult.Failure) {
            return when (result.error) {
                AppError.NAME_TOO_LONG -> SpreadsheetIssueReason.NAME_TOO_LONG
                AppError.INVALID_NAME_CHARACTER -> SpreadsheetIssueReason.INVALID_NAME_CHARACTER
                else -> SpreadsheetIssueReason.EMPTY_NAME
            }
        }
        val valid = NameRules.category(cat) is AppResult.Success
        val key = if (valid) NameRules.normalize(cat) else null
        val matched = key?.let { categories[kind to it] }
        val fallback = categories[kind to SystemCategories.UNDEFINED_NORMALIZED]
        val entry = SheetEntry(kind, matched ?: fallback ?: 0, title, fen, day.toString())
        stage.add(entry, matched == null || matched == fallback)
        return null
    }
}
