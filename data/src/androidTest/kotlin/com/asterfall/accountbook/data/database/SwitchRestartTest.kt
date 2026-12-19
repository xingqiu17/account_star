package com.asterfall.accountbook.data.database

import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.data.storage.ActiveLedgerStore
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.LedgerSwitch
import com.asterfall.accountbook.data.storage.OpenPlan
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SwitchRestartTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule val temp = TemporaryFolder(context.cacheDir)
    private val store by lazy {
        ActiveLedgerStore(
            File(temp.root, "databases/ledger.db"),
            temp.newFolder("records"),
            temp.newFolder("local")
        )
    }

    @Test
    fun backgroundOpenRejectsFreshPendingMissingOrCorruptWithoutCreation() = runBlocking {
        val manager = LedgerSessionManager(context, store)
        assertNull(manager.openExistingOnly())
        assertEquals(OpenPlan.Fresh, store.inspect())
        val id = UUID.randomUUID().toString()
        store.begin(id)
        assertNull(manager.openExistingOnly())
        assertFalse(store.database.exists())
        store.database.writeText("invalid")
        store.publish(id)
        assertNull(manager.openExistingOnly())
        assertEquals("invalid", store.database.readText())
    }

    @Test
    fun revokedBackgroundSessionDoesNotBlockReopenOrRecovery() = runBlocking {
        val manager = LedgerSessionManager(context, store)
        val id = manager.open().id
        manager.close()
        try {
            val first = requireNotNull(manager.openExistingOnly())
            first.guard.revoke(LedgerProblem.CORRUPT)
            val reopened = manager.open()
            assertEquals(id, reopened.id)
            assertFalse(first.database.isOpen)
            manager.close()
            val second = requireNotNull(manager.openExistingOnly())
            second.guard.revoke(LedgerProblem.CORRUPT)
            manager.faultExclusive { assertFalse(second.database.isOpen) }
            assertEquals(id, manager.openExistingOnly()?.id)
        } finally {
            manager.close()
        }
    }

    @Test
    fun restartCompletesVerifiedStaging() = restart(false)

    @Test
    fun restartCompletesAlreadyInstalledFile() = restart(true)

    private fun restart(installed: Boolean) = runBlocking {
        val initial = LedgerSessionManager(context, store)
        val id = initial.open().id
        initial.close()
        val plan = OpenPlan.Switching(id, "restore-$id.db")
        val change = LedgerSwitch(store, plan)
        change.prepare()
        if (!installed) assertTrue(store.database.renameTo(change.staged))
        store.switching(plan)
        val restarted = LedgerSessionManager(context, store)
        assertNull(restarted.openExistingOnly())
        assertEquals(plan, store.inspect())
        try {
            assertEquals(id, restarted.open().id)
            assertEquals(OpenPlan.Existing(id, false), store.inspect())
            assertTrue(store.database.isFile)
            assertFalse(change.staged.exists())
        } finally {
            restarted.close()
        }
    }
}
