package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult

object AmountRules {
    private const val SCALE = 2
    private const val FEN_PER_YUAN = 100

    private val amountPattern = Regex("[0-9]*([.][0-9]{0,$SCALE})?")

    fun acceptsInput(text: String): Boolean =
        amountPattern.matches(text) && (toFen(text) ?: Long.MAX_VALUE) <= Money.MAX_FEN

    fun parse(text: String): AppResult<Money> {
        val fen = if (amountPattern.matches(text)) toFen(text) else null
        return if (fen != null && fen in 1..Money.MAX_FEN) {
            AppResult.Success(Money(fen))
        } else {
            AppResult.Failure(AppError.INVALID_AMOUNT)
        }
    }

    private fun toFen(text: String): Long? {
        // 先限制元的范围，再换算为分，避免很长的输入乘以 100 后溢出。
        val yuan = text.substringBefore('.').ifEmpty { "0" }.toLongOrNull()
        if (yuan == null || yuan > Money.MAX_FEN / FEN_PER_YUAN) return null
        val fraction = text.substringAfter('.', "").padEnd(SCALE, '0').toLong()
        return yuan * FEN_PER_YUAN + fraction
    }

    fun editText(amount: Money): String = format(amount.fen, grouped = false)

    fun display(fen: Long): String = format(fen, grouped = true)

    fun detail(amount: Money, type: TransactionType): String =
        (if (type == TransactionType.INCOME) "+" else "−") + display(amount.fen)

    private const val GROUP_SIZE = 3

    private fun format(fen: Long, grouped: Boolean): String {
        // 直接处理十进制位，避免对 Long.MIN_VALUE 求绝对值。
        val digits = fen.toString().removePrefix("-").padStart(SCALE + 1, '0')
        val yuan = digits.dropLast(SCALE)
        val fraction = digits.takeLast(SCALE).trimEnd('0')
        val integer = if (grouped) {
            yuan.reversed().chunked(
                GROUP_SIZE
            ).joinToString(",").reversed()
        } else {
            yuan
        }
        return (if (fen < 0) "−" else "") + integer + (if (fraction.isEmpty()) "" else ".$fraction")
    }
}
