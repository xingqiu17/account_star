package com.asterfall.accountbook.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LedgerTotalsTest {
    @Test
    fun refundIncreasesIncomeWithoutChangingExpenseAndOverflowNeverWraps() {
        val lunch = LedgerTotals().add(TransactionType.EXPENSE, Money(3250))
        assertEquals(-3250L, lunch.balanceFen)
        val refunded = lunch.add(TransactionType.INCOME, Money(3250))
        assertEquals(0L, refunded.balanceFen)
        assertEquals(3250L, refunded.expenseFen)
        assertEquals(6750L, lunch.add(TransactionType.INCOME, Money(10000)).balanceFen)
        val large = LedgerTotals(incomeFen = Money.MAX_FEN).add(TransactionType.INCOME, Money(1))
        assertEquals(10000000000L, large.incomeFen)
        assertThrows(ArithmeticException::class.java) {
            LedgerTotals(expenseFen = Long.MAX_VALUE).add(TransactionType.EXPENSE, Money(1))
        }
    }
}
