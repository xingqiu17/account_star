package com.asterfall.accountbook.feature.entry

import org.junit.Assert.assertEquals
import org.junit.Test

class AmountKeyboardMetricsTest {
    @Test
    fun regularHeightUsesThreeColumnsRegardlessOfWidthOrFontScale() {
        val regular = KeyboardMetrics(3, 54, 22, 5, 6)
        assertEquals(regular, amountKeyboardMetrics(560f, 317f))
        assertEquals(regular, amountKeyboardMetrics(640f, 420f))
    }

    @Test
    fun shortWindowRespectsBothWidthBreakpoints() {
        assertEquals(KeyboardMetrics(3, 44, 19, 3, 4), amountKeyboardMetrics(559f, 316f))
        assertEquals(KeyboardMetrics(6, 44, 18, 3, 2), amountKeyboardMetrics(559f, 317f))
        assertEquals(KeyboardMetrics(6, 44, 18, 3, 2), amountKeyboardMetrics(559f, 341f))
        assertEquals(KeyboardMetrics(6, 44, 18, 3, 5), amountKeyboardMetrics(360f, 342f))
    }
}
