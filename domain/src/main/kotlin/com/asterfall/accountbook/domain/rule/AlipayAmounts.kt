package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppResult

internal object AlipayAmounts {
    private const val PAID = "实付金额|实际付款|实际支付|实付"
    private const val CREDIT = "退款到账金额|实际到账金额|实际到账|到账金额"
    private const val PRICE = "原价|应付金额|应付|订单金额|原支付金额"
    private const val DISCOUNT = "优惠金额|优惠|红包抵扣|红包|立减|抵扣"
    private const val REQUEST = "申请退款金额|退款申请金额|退款金额"
    private const val INCIDENTAL = "(?:余额|额度|手续费|服务费|运费|税费|积分|奖励金|收益)(?:金额)?"
    private const val MAIN = "(?:支付|付款|转账|收款|交易)金额"
    private const val LABEL = "$PAID|$CREDIT|$PRICE|$DISCOUNT|$REQUEST|$INCIDENTAL|$MAIN"
    private const val CNY = "人民币|RMB|CNY|[¥￥]"
    private const val NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?"
    private val token = Regex(
        "(?<![0-9.,])(?:($LABEL)[:：\\s]*)?([+−-]?[ \\t]*(?:(?:$CNY)\\s*)?[+−-]?)" +
            "($NUMBER)(?![0-9]|[.,][0-9])(?:\\s*元)?",
        RegexOption.IGNORE_CASE
    )
    private val incomplete = Regex("$CNY|$LABEL|[0-9.]\\s*元|(?m)^\\s*[0-9.]+\\s*$")
    private val currency = Regex("$CNY|元", RegexOption.IGNORE_CASE)
    private val principal = Regex(MAIN)
    private val incidental = Regex(INCIDENTAL)
    private val paid = Regex(PAID)
    private val credit = Regex(CREDIT)
    private val price = Regex(PRICE)
    private val discount = Regex(DISCOUNT)
    private val request = Regex(REQUEST)

    fun isField(line: String) = incomplete.containsMatchIn(line)

    // 无标签金额须为独立金额，不能把未知字段的数字当作本金。
    private fun standalone(
        text: String,
        range: IntRange,
        unlabeled: Boolean,
        fieldEnd: Int
    ): Boolean {
        val before = text.getOrNull(range.first - 1) ?: '\n'
        val after = text.getOrNull(range.last + 1) ?: '\n'
        val isolated = before in "\n，；;" && after in "\n，；;"
        // 标题已剥离；只放行紧邻的已解析金额字段，或可核实标签的非金额节点。
        val end = range.first - 1
        if (!unlabeled || text.getOrNull(end) != '\n' || end == fieldEnd) return isolated
        val start = text.lastIndexOf('\n', end - 1) + 1
        val previous = text.substring(start, end).trim()
        val labelStart = text.lastIndexOf('\n', start - 2) + 1
        val label = text.substring(labelStart, (start - 1).coerceAtLeast(0)).trim()
        return isolated &&
            (previous.isEmpty() || AlipayResultExtractor.isResultField(label, previous))
    }

    fun actual(text: String, type: TransactionType, refund: Boolean): Long? {
        val amounts = Breakdown(type == TransactionType.EXPENSE, refund)
        var yuan = false
        var fieldEnd = -1
        val rest = token.replace(text) { match ->
            val (label, prefix, digits) = match.destructured
            if (label.isNotEmpty()) fieldEnd = match.range.last + 1
            if (incidental.matches(label)) return@replace "\n"
            val explicit = currency.containsMatchIn(match.value)
            val main = label.isEmpty() || principal.matches(label)
            if (main && (!explicit || !standalone(text, match.range, label.isEmpty(), fieldEnd))) {
                return@replace match.value
            }
            yuan = yuan || explicit
            val money = AmountRules.parse(digits.replace(",", "")) as? AppResult.Success
            val sign = prefix.filter { it in "+−-" }
            if (money != null && amounts.add(label, sign, money.data.fen)) {
                "\n"
            } else {
                // 非法金额不能从剩余文本中消失。
                "¥"
            }
        }
        return if (yuan && !isField(rest)) amounts.resolve() else null
    }

    private class Breakdown(private val expense: Boolean, private val refund: Boolean) {
        private val main = mutableSetOf<Long>()
        private val actual = mutableSetOf<Long>()
        private val prices = mutableListOf<Long>()
        private val reductions = mutableListOf<Long>()
        private var requested = false

        fun add(label: String, sign: String, fen: Long): Boolean {
            if (discount.matches(label)) return expense && sign != "+" && reductions.add(fen)
            return when {
                price.matches(label) -> prices.add(fen)

                request.matches(label) -> {
                    requested = true
                    refund
                }

                !validSign(sign) -> false

                label.isEmpty() || principal.matches(label) -> main.record(fen)

                (if (expense) paid else credit).matches(label) -> actual.record(fen)

                else -> false
            }
        }

        private fun MutableSet<Long>.record(fen: Long): Boolean {
            add(fen)
            return size == 1
        }

        private fun validSign(sign: String) = when (sign) {
            "" -> true
            "+" -> !expense
            "-", "−" -> expense
            else -> false
        }

        fun resolve(): Long? {
            val value = main.singleOrNull()
            return when {
                actual.isNotEmpty() -> actual.singleOrNull()?.takeIf { paid ->
                    main.all { it == paid }
                }

                requested || value == null -> null

                prices.isEmpty() && reductions.isEmpty() -> value

                !refund && prices.singleOrNull() == value + reductions.sum() -> value

                else -> null
            }
        }
    }
}
