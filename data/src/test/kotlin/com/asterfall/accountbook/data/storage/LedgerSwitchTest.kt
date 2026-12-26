package com.asterfall.accountbook.data.storage

import com.asterfall.accountbook.data.database.CaptureTransitions
import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LedgerSwitchTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val plan = OpenPlan.Switching(id, "restore-$id.db")
    private val store by lazy {
        ActiveLedgerStore(
            File(temp.root, "databases/ledger.db"),
            temp.newFolder("records"),
            temp.newFolder("local")
        )
    }

    private val transitions get() = CaptureTransitions(temp.root)

    @Test
    fun boundaryWriteFailureKeepsSwitchPendingAndQuarantineIntact() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.staged.writeText(id)
        store.database.parentFile!!.mkdirs()
        val originals = listOf("ledger.db", "ledger.db-wal", "ledger.db-shm", "ledger.db-journal")
        originals.forEach { File(store.database.parentFile, it).writeText("old-$it") }
        change.preserveAndMark()
        val blocked = temp.newFolder("capture_pending_replacement.tmp")
        assertThrows(IOException::class.java) {
            change.finish(transitions::pendingReplacement) { assertEquals(id, it.readText()) }
        }
        assertEquals(plan, store.inspect())
        val saved = File(store.local, "quarantine").listFiles()!!.single()
        originals.forEach { assertEquals("old-$it", File(saved, it).readText()) }
        assertTrue(blocked.delete())
        LedgerSwitch(store, plan).finish(transitions::pendingReplacement) {
            assertEquals(id, it.readText())
        }
        assertEquals(OpenPlan.Existing(id, false), store.inspect())
    }

    @Test
    fun resumesOnlyNamedStagedOrVerifiedInstalledFile() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.staged.writeText(id)
        change.preserveAndMark()
        assertEquals(plan, store.inspect())
        assertFalse(store.database.exists())
        assertThrows(IOException::class.java) {
            LedgerSwitch(store, plan).finish(transitions::pendingReplacement) {
                if (it == store.database) throw IOException()
                assertEquals(id, it.readText())
            }
        }
        assertEquals(plan, store.inspect())
        assertFalse(change.staged.exists())
        LedgerSwitch(store, plan).finish(transitions::pendingReplacement) {
            assertEquals(id, it.readText())
        }
        assertEquals(OpenPlan.Existing(id, false), store.inspect())
        assertTrue(File(store.local, "used").exists())
    }

    @Test
    fun invalidTargetOrLocatorNeverGuessesOrOverwrites() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.preserveAndMark()
        assertThrows(LedgerFault::class.java) {
            change.finish(transitions::pendingReplacement) { error("missing") }
        }
        change.staged.writeText(id)
        store.database.writeText("wrong")
        assertThrows(IllegalStateException::class.java) {
            change.finish(transitions::pendingReplacement) { check(it.readText() == id) }
        }
        assertEquals("wrong", store.database.readText())
        assertEquals(id, change.staged.readText())
        File(temp.root, "records/active").writeText("switching:$id:../ledger.db")
        assertThrows(LedgerFault::class.java) { store.inspect() }
    }

    @Test
    fun failedLocatorCommitRollsBackEveryMovedFile() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        store.database.parentFile!!.mkdirs()
        val files = listOf("", "-wal", "-shm", "-journal").map { File(store.database.path + it) }
        files.forEach { it.writeText(it.name) }
        File(temp.root, "records/active").mkdir()
        assertThrows(IOException::class.java) { change.preserveAndMark() }
        files.forEach { assertEquals(it.name, it.readText()) }
    }
}
