package com.asterfall.accountbook.domain.rule

import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppResult
import org.junit.Assert.assertEquals
import org.junit.Test

class AmountRulesTest {
    @Test
    fun decimalAmountsUseExactFenEvenAtTheLimit() {
        mapOf(
            "0.01" to 1L,
            "32.50" to 3250L,
            "35.05" to 3505L,
            "1000.20" to 100020L,
            "99999999.99" to 9999999999L
        ).forEach { (input, fen) ->
            assertEquals(input, AppResult.Success(Money(fen)), AmountRules.parse(input))
        }
    }

    @Test
    fun acceptsMissingIntegerOrFractionButRejectsInvalidAmountsWithoutRounding() {
        assertEquals(AppResult.Success(Money(50)), AmountRules.parse(".5"))
        assertEquals(AppResult.Success(Money(3500)), AmountRules.parse("35."))
        assertEquals(AppResult.Success(Money(3500)), AmountRules.parse("35"))
        listOf(
            "", ".", "0", "0.", "0.00", "-1", "+1", "1,000", " 1", "1e1", "1..0",
            "1000.209", "35.555", "1.000", "100000000", "922337203685477581", "9".repeat(10000)
        ).forEach { input ->
            org.junit.Assert.assertTrue(AmountRules.parse(input) is AppResult.Failure)
        }
    }

    @Test
    fun displayUsesGroupingAndDirectionWhileEditingUsesPlainText() {
        val amount = Money(100020)
        assertEquals("1000.2", AmountRules.editText(amount))
        assertEquals("1,000.2", AmountRules.display(amount.fen))
        assertEquals("+1,000.2", AmountRules.detail(amount, TransactionType.INCOME))
        assertEquals("−1,000.2", AmountRules.detail(amount, TransactionType.EXPENSE))
        assertEquals("−32.5", AmountRules.display(-3250))
        assertEquals("35.05", AmountRules.display(3505))
        assertEquals("0", AmountRules.display(0))
        assertEquals("100,000,000", AmountRules.display(10000000000))
        assertEquals("−92,233,720,368,547,758.08", AmountRules.display(Long.MIN_VALUE))
    }
}
