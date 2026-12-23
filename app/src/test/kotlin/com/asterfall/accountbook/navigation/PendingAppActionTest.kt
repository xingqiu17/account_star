package com.asterfall.accountbook.navigation

import android.content.Intent
import com.asterfall.accountbook.feature.backup.ProtectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingAppActionTest {
    @Test
    fun viewAndSendOnlyAcceptContentWithAuthority() {
        val uri = "content://provider/document/a%20b.csv"
        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) {
            assertEquals(
                PendingAppAction.ImportSpreadsheet(uri),
                parseAction(action, uri, null, null)
            )
            for (bad in listOf(
                null,
                "file:///a.csv",
                "content:///a",
                "content://x/%",
                "https://x"
            )) {
                assertNull(parseAction(action, bad, null, null))
            }
        }
        assertNull(parseAction(Intent.ACTION_MAIN, uri, null, null))
    }

    @Test
    fun waitForDestinationDraftAndProtectionSession() {
        val idle = ProtectionState()
        assertFalse(canConsume(null, null, idle))
        assertFalse(canConsume("entry", "ledger", idle))
        assertFalse(canConsume("entry/{id}", "ledger", idle))
        assertFalse(canConsume("categories/{type}", "entry", idle))
        assertFalse(canConsume("ledger", null, idle.copy(busy = true)))
        assertFalse(canConsume("ledger", null, idle.copy(inspecting = true)))
        assertFalse(canConsume("ledger", null, idle.copy(exported = "file")))
        assertTrue(canConsume("ledger", null, idle))
    }

    @Test
    fun editingRequiresBothEventIdAndPersistentToken() {
        assertNull(parseAction(null, null, "event-1", null))
        assertNull(parseAction(null, null, null, "token-1"))
        assertNull(parseAction(null, null, "", "token-1"))
        assertNull(parseAction(null, null, "event-1", " "))
        assertEquals(
            PendingAppAction.EditCaptured("event-1", "token-1"),
            parseAction(null, null, "event-1", "token-1")
        )
    }
}
