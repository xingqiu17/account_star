package com.asterfall.accountbook.domain.change

import com.asterfall.accountbook.domain.model.ExpenseSummary
import java.math.BigInteger
import java.math.RoundingMode

// 分子、分母保留到展示边界，乘法及均额分解不受 Long 交叉乘积上限影响。
class Fraction private constructor(val numerator: BigInteger, val denominator: BigInteger) :
    Comparable<Fraction> {
    constructor(value: Long, divisor: Long = 1) : this(value.toBigInteger(), divisor.toBigInteger())

    init {
        require(denominator.signum() > 0)
    }

    internal companion object {
        fun fromScaled(sum: BigInteger, months: Long) = Fraction(sum, months.toBigInteger())
    }

    val sign get() = numerator.signum()
    fun abs() = Fraction(numerator.abs(), denominator)
    operator fun plus(other: Fraction) = Fraction(
        numerator * other.denominator + other.numerator * denominator,
        denominator * other.denominator
    )
    operator fun minus(other: Fraction) = this + Fraction(-other.numerator, other.denominator)
    operator fun times(other: Fraction) =
        Fraction(numerator * other.numerator, denominator * other.denominator)
    operator fun div(other: Fraction) =
        Fraction(numerator * other.denominator, denominator * other.numerator)

    override fun compareTo(other: Fraction) =
        (numerator * other.denominator).compareTo(other.numerator * denominator)

    fun decimal(scale: Int) = numerator.toBigDecimal()
        .divide(denominator.toBigDecimal(), scale, RoundingMode.HALF_UP)
    fun rounded() = decimal(0).longValueExact()
    fun ceiling() = numerator.toBigDecimal()
        .divide(denominator.toBigDecimal(), 0, RoundingMode.CEILING).longValueExact()
}

val emptyExpense = ExpenseSummary(0, 0)

operator fun ExpenseSummary.plus(other: ExpenseSummary) = ExpenseSummary(
    Math.addExact(count, other.count),
    Math.addExact(totalFen, other.totalFen)
)

val ExpenseSummary.perEntry get() = if (count == 0L) null else Fraction(totalFen, count)

class ExpenseComparison(val monthly: List<ExpenseSummary>) {
    val current = monthly.first()
    val prior = monthly.drop(1).fold(emptyExpense, ExpenseSummary::plus)
    private val divisor = monthly.lastIndex.toLong()
    val baseline get() = Fraction(prior.totalFen, divisor)
    val baselineCount get() = Fraction(prior.count, divisor)
    val delta = Fraction(current.totalFen) - baseline
    val countDelta get() = Fraction(current.count) - baselineCount
    val rate get() = if (prior.totalFen == 0L) null else delta / baseline
    val singleSide get() = (current.count == 0L) != (prior.count == 0L)

    fun daily(window: ChangeWindow) = Fraction(current.totalFen, window.current.days.toLong()) to
        Fraction(prior.totalFen, window.previous.sumOf { it.days.toLong() })

    fun effects(): Effects? {
        val p = current.perEntry
        val q = prior.perEntry
        if (p == null || q == null) return null
        val two = Fraction(2)
        return Effects(
            countDelta * (p + q) / two,
            (p - q) * (Fraction(current.count) + baselineCount) / two
        )
    }

    class Effects(val frequency: Fraction, val average: Fraction)
}

// 同一层分母均为 N，先累加分子，避免累加大量分数导致分母膨胀。
fun Iterable<ExpenseComparison>.movement(direction: Int): Fraction {
    var sum = BigInteger.ZERO
    var months = 1L
    for (row in this) {
        months = row.monthly.lastIndex.toLong()
        if (row.delta.sign == direction) sum += row.delta.numerator.abs()
    }
    return Fraction.fromScaled(sum, months)
}
