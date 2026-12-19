package com.asterfall.accountbook.data.storage

import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActiveLedgerStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val id = UUID.randomUUID().toString()

    private fun store() = ActiveLedgerStore(
        File(temp.root, "databases/ledger.db"),
        File(temp.root, "files/ledger"),
        File(temp.root, "no_backup/ledger")
    )

    @Test
    fun onlyACompleteVerifiedPairCanBePublished() {
        val store = store()
        assertEquals(OpenPlan.Fresh, store.inspect())
        store.begin(id)
        assertThrows(LedgerFault::class.java) { store.inspect() }
        store.database.writeText("test fixture")
        assertEquals(OpenPlan.Existing(id, pending = true), store().inspect())
        assertThrows(LedgerFault::class.java) { store.publish(UUID.randomUUID().toString()) }
        store.publish(id)
        assertEquals(OpenPlan.Existing(id, pending = false), store().inspect())
        assertThrows(LedgerFault::class.java) { store.begin(id) }
    }

    @Test
    fun missingOrEmptyOldFileNeverCreatesANewLedger() {
        val store = store()
        store.begin(id)
        store.database.createNewFile()
        assertThrows(LedgerFault::class.java) { store.inspect() }
        store.database.writeText("test fixture")
        store.publish(id)
        assertTrue(store.database.delete())
        assertThrows(LedgerFault::class.java) { store().inspect() }
        assertTrue(!store.database.exists())
    }

    @Test
    fun leftoverFilesAndInaccessibleDirectoriesBlockBootstrap() {
        val store = store()
        store.database.parentFile!!.mkdirs()
        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            val file = File(store.database.path + suffix)
            file.writeText("test fixture")
            assertThrows(LedgerFault::class.java) { store.inspect() }
            assertEquals("test fixture", file.readText())
            assertTrue(file.delete())
        }
        File(temp.root, "files/ledger").mkdirs()
        File(temp.root, "files/ledger/active.tmp").writeText("incomplete")
        assertThrows(LedgerFault::class.java) { store.inspect() }
        val invalid = temp.newFile("not-a-directory")
        assertThrows(LedgerFault::class.java) {
            ActiveLedgerStore(store.database, invalid, invalid).inspect()
        }
    }

    @Test
    fun missingLocalMarkerAllowsAPairedRestoreButNotAnOrphan() {
        val store = store()
        store.begin(id)
        store.database.writeText("test fixture")
        store.publish(id)
        val restored = ActiveLedgerStore(
            store.database,
            File(temp.root, "files/ledger"),
            File(temp.root, "new-device")
        )
        assertEquals(OpenPlan.Existing(id, pending = false), restored.inspect())
        restored.publish(id)
        assertTrue(File(temp.root, "new-device/used").isFile)
        val locator = File(temp.root, "files/ledger/active")
        locator.writeText("invalid")
        assertThrows(LedgerFault::class.java) { restored.inspect() }
        assertTrue(locator.delete())
        assertThrows(LedgerFault::class.java) { restored.inspect() }
        assertTrue(store.database.delete())
        assertThrows(LedgerFault::class.java) { store.inspect() }
    }

    @Test
    fun localRecoveryTraceBlocksBootstrapButDoesNotInvalidatePairedFiles() {
        val store = store()
        store.begin(id)
        store.database.writeText("test fixture")
        store.publish(id)
        val trace = File(temp.root, "no_backup/ledger/recovery")
        trace.writeText("incomplete")
        assertEquals(OpenPlan.Existing(id, pending = false), store.inspect())
        val orphan = ActiveLedgerStore(
            File(temp.root, "another/ledger.db"),
            File(temp.root, "another/records"),
            temp.newFolder("orphaned")
        )
        File(temp.root, "orphaned/recovery").writeText("incomplete")
        assertThrows(LedgerFault::class.java) { orphan.inspect() }
        assertEquals("incomplete", trace.readText())
    }
}
