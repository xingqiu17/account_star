package com.asterfall.accountbook.data.storage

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

    @Test
    fun resumesOnlyNamedStagedOrVerifiedInstalledFile() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.staged.writeText(id)
        change.preserveAndMark()
        assertEquals(plan, store.inspect())
        assertFalse(store.database.exists())
        assertThrows(IOException::class.java) {
            LedgerSwitch(store, plan).finish {
                if (it == store.database) throw IOException()
                assertEquals(id, it.readText())
            }
        }
        assertEquals(plan, store.inspect())
        assertFalse(change.staged.exists())
        LedgerSwitch(store, plan).finish { assertEquals(id, it.readText()) }
        assertEquals(OpenPlan.Existing(id, false), store.inspect())
        assertTrue(File(store.local, "used").exists())
    }

    @Test
    fun invalidTargetOrLocatorNeverGuessesOrOverwrites() {
        val change = LedgerSwitch(store, plan)
        change.prepare()
        change.preserveAndMark()
        assertThrows(LedgerFault::class.java) { change.finish { error("missing") } }
        change.staged.writeText(id)
        store.database.writeText("wrong")
        assertThrows(IllegalStateException::class.java) {
            change.finish { check(it.readText() == id) }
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
