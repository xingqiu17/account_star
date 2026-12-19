package com.asterfall.accountbook.feature.entry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryInputTest {
    private var requests = 0
    private val input = EntryInput { requests++ }

    @Test
    fun hiddenAfterVisibleReturnsOnceAndResetsForNextName() {
        input.nameFocus(true)
        input.observe(active = true, visible = false)
        input.observe(active = true, visible = true)
        assertTrue(input.naming)
        input.observe(active = true, visible = false)
        assertFalse(input.naming)
        input.nameFocus(true)
        input.observe(active = true, visible = false)
        assertTrue(input.naming)
        assertEquals(1, requests)
    }

    @Test
    fun hardwareKeyboardKeepsNameUntilAmountTap() {
        input.nameFocus(true)
        repeat(3) { input.observe(active = true, visible = false) }
        assertEquals(0, requests)
        input.amount()
        assertFalse(input.naming)
        assertEquals(1, requests)
    }

    @Test
    fun dialogSavingOrPauseInterruptsImeObservation() {
        input.nameFocus(true)
        input.observe(active = true, visible = true)
        input.observe(active = false, visible = false)
        input.observe(active = true, visible = false)
        assertTrue(input.naming)
        assertEquals(0, requests)
    }

    @Test
    fun firstBackOnlyReturnsToAmount() {
        input.nameFocus(true)
        input.observe(active = true, visible = true)
        assertTrue(input.consumeBack())
        input.observe(active = true, visible = false)
        assertFalse(input.consumeBack())
        assertEquals(1, requests)
    }
}
