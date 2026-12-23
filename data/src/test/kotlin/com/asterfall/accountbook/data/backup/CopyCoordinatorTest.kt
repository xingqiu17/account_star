package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class CopyFixture :
    CopyRecords,
    CopySource,
    LedgerHandle {
    override val invalidation = emptyFlow<AppError>()
    var saved = CopyRecord()
    var revision = 0L
    var attempts = 0
    var fail = false
    var verified = true
    var permission = true
    var noSpace = false
    override fun available(tree: String) = permission
    var hold: CompletableDeferred<Unit>? = null
    val removed = mutableListOf<String>()
    val writes = mutableListOf<Pair<String, Long>>()
    override suspend fun read() = saved
    override suspend fun save(record: CopyRecord) {
        saved = record
    }

    override suspend fun version(handle: LedgerHandle) = BookVersion("book", revision, "")
    override fun current(handle: LedgerHandle) = true
    override fun authorize(tree: String) = tree
    override fun verified(record: CopyRecord) = verified
    override suspend fun write(handle: LedgerHandle, record: CopyRecord): Published {
        val snapshot = version(handle)
        attempts++
        hold?.await()
        writes.add(requireNotNull(record.status.directoryUri) to snapshot.revision)
        if (noSpace) throw com.asterfall.accountbook.data.database.Rejected(AppError.NO_SPACE)
        if (fail) throw IOException()
        return Published(DocumentRef("doc$attempts", "name$attempts", "hash"), snapshot)
    }

    override fun cleanup(tree: String, document: DocumentRef) {
        removed.add(document.uri)
        throw IOException()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CopyCoordinatorTest {
    private val source = CopyFixture()

    private suspend fun TestScope.open(): CopyCoordinator {
        val copies = CopyCoordinator(source, source, backgroundScope) { testScheduler.currentTime }
        copies.activate(source)
        return copies
    }

    @Test
    fun emptyBookRotatesOnlyAfterSuccessAndKeepsOldDirectory() = runTest {
        val copies = open()
        copies.configure("one")
        runCurrent()
        assertEquals(0L, copies.status.value.syncedRevision)
        assertNull(source.saved.previous)
        copies.retry()
        runCurrent()
        assertEquals("doc1", source.saved.previous?.uri)
        source.fail = true
        copies.retry()
        runCurrent()
        assertEquals(CopyState.RETRY, copies.status.value.state)
        assertEquals("doc2", source.saved.latest?.uri)
        assertTrue(source.removed.isEmpty())
        source.fail = false
        copies.retry()
        runCurrent()
        assertEquals(listOf("doc1"), source.removed)
        assertEquals(CopyState.CURRENT, copies.status.value.state)
        copies.configure("two")
        runCurrent()
        assertNull(source.saved.previous)
        copies.configure(null)
        runCurrent()
        assertEquals(CopyState.DISABLED, copies.status.value.state)
        assertEquals(listOf("doc1"), source.removed)
    }

    @Test
    fun publishesCapturedRevisionThenCatchesUpAndDrainWaits() = runTest {
        source.revision = 42
        val copies = open()
        val release = CompletableDeferred<Unit>()
        source.hold = release
        copies.configure("one")
        runCurrent()
        source.revision = 43
        copies.onLedgerChanged("book", 43)
        var drained = false
        val resume = CompletableDeferred<Unit>()
        launch {
            copies.paused {
                drained = true
                resume.await()
            }
        }
        runCurrent()
        assertFalse(drained)
        release.complete(Unit)
        runCurrent()
        assertTrue(drained)
        assertEquals(42L, source.saved.status.syncedRevision)
        assertEquals(CopyState.PENDING, copies.status.value.state)
        resume.complete(Unit)
        runCurrent()
        assertEquals(43L, source.saved.status.syncedRevision)
        assertEquals("doc1", source.saved.previous?.uri)
    }

    @Test
    fun mergeRetryAndRestartCompensation() = runTest {
        val copies = open()
        copies.configure("one")
        runCurrent()
        repeat(8) {
            source.revision++
            copies.onLedgerChanged("book", source.revision)
            advanceTimeBy(2000)
        }
        assertEquals(2, source.attempts)
        assertEquals(8L, source.saved.status.syncedRevision)
        source.revision++
        open()
        runCurrent()
        assertEquals(9L, source.saved.status.syncedRevision)
        open()
        runCurrent()
        assertEquals(3, source.attempts)
    }

    @Test
    fun missingLatestOnRestartKeepsPreviousAndRetriesAreBounded() = runTest {
        val copies = open()
        copies.configure("one")
        runCurrent()
        copies.retry()
        runCurrent()
        source.verified = false
        val restarted = open()
        runCurrent()
        assertEquals("doc3", source.saved.latest?.uri)
        assertEquals("doc1", source.saved.previous?.uri)
        assertTrue(source.removed.isEmpty())
        source.fail = true
        restarted.retry()
        advanceTimeBy(1_000_000)
        assertEquals(CopyState.BLOCKED, restarted.status.value.state)
        assertEquals(9, source.attempts)
        assertEquals("doc3", source.saved.latest?.uri)
    }

    @Test
    fun restoredWithoutPermissionBlocksAndForgetsSuccess() = runTest {
        val copies = open()
        copies.configure("one")
        runCurrent()
        source.permission = false
        val restored = open()
        runCurrent()
        val status = restored.status.value
        assertEquals(CopyState.BLOCKED, status.state)
        assertEquals(AppError.DIRECTORY_UNAVAILABLE, status.lastError)
        assertNull(status.lastSuccessAtMillis)
        assertNull(status.syncedRevision)
        assertEquals(1, source.attempts)
    }

    @Test
    fun workerClaimsOnlyOnceAndRejectsChangedTargetOrLedger() = runTest {
        val copies = open()
        val queued = mutableListOf<CopyTicket>()
        copies.enqueue = { ticket, _ -> queued.add(ticket) }
        copies.configure("one")
        val first = queued.single()
        copies.compensate(source, first.copy(ledger = "obsolete"))
        copies.compensate(source, first.copy(target = "obsolete"))
        assertEquals(0, source.attempts)
        copies.compensate(source, first)
        copies.compensate(source, first)
        runCurrent()
        assertEquals(1, source.attempts)
        copies.configure(null)
        copies.compensate(source, first)
        assertEquals(1, source.attempts)
    }

    @Test
    fun sharedBudgetAndBackoffSurviveWorkerAndRestart() = runTest {
        source.fail = true
        val copies = open()
        val delays = mutableListOf<Long>()
        copies.enqueue = { _, wait -> delays.add(wait) }
        copies.configure("one")
        copies.compensate(source, CopyTicket("book", source.saved.target, 0))
        advanceTimeBy(1_000_000)
        assertEquals(listOf(0L, 30000L, 60000L, 120000L, 240000L, 480000L), delays)
        assertEquals(5, source.saved.status.retryCount)
        val blocked = open()
        runCurrent()
        assertEquals(CopyState.BLOCKED, blocked.status.value.state)
        assertEquals(6, source.attempts)
        source.noSpace = true
        blocked.retry()
        runCurrent()
        assertEquals(AppError.NO_SPACE, blocked.status.value.lastError)
        assertEquals(CopyState.BLOCKED, blocked.status.value.state)
    }

    @Test
    fun changingTargetDrainsOldWrites() = checkDrain("two")

    @Test
    fun disablingCopiesDrainsOldWrites() = checkDrain(null)

    @Test
    fun coldStartBackgroundChangeActivatesAndEnqueuesCopy() = runTest {
        val setup = open()
        setup.configure("one")
        runCurrent()
        assertEquals(1, source.attempts)
        // 模拟冷启动后的全新协调器：未调用前台 activate，仅收到后台自动记账变更。
        source.revision = 1
        val cold = CopyCoordinator(source, source, backgroundScope) { testScheduler.currentTime }
        val queued = mutableListOf<CopyTicket>()
        cold.enqueue = { ticket, _ -> queued.add(ticket) }
        cold.onLedgerChanged("", 1L, source)
        assertEquals(CopyState.PENDING, source.saved.status.state)
        assertEquals(1, queued.size)
        assertEquals("book", queued.single().ledger)
        runCurrent()
        assertEquals(2, source.attempts)
        assertEquals(1L, source.saved.status.syncedRevision)
    }

    private fun checkDrain(next: String?) = runTest {
        val copies = open()
        val release = CompletableDeferred<Unit>()
        source.hold = release
        copies.configure("one")
        runCurrent()
        assertEquals(1, source.attempts)
        val change = launch {
            copies.configure(next)
            assertEquals("one" to 0L, source.writes.first())
        }
        runCurrent()
        assertFalse(change.isCompleted)
        assertEquals("one", source.saved.status.directoryUri)
        release.complete(Unit)
        runCurrent()
        assertTrue(change.isCompleted)
        assertEquals(next, source.saved.status.directoryUri)
        assertNull(source.saved.previous)
        source.revision++
        copies.onLedgerChanged("book", source.revision)
        advanceTimeBy(4000)
        assertEquals(listOf("one" to 0L), source.writes.filter { it.first == "one" })
        assertEquals(if (next == null) 1 else 3, source.writes.size)
        if (next != null) assertEquals(next to 1L, source.writes.last())
    }

    @Test
    fun ordinaryChangePreservesPreviousWhenLatestWasDamaged() = runTest {
        val copies = open()
        copies.configure("one")
        runCurrent()
        source.revision++
        copies.onLedgerChanged("book", source.revision)
        advanceTimeBy(4000)
        assertEquals("doc1", source.saved.previous?.uri)
        assertEquals("doc2", source.saved.latest?.uri)
        source.verified = false
        source.revision++
        copies.onLedgerChanged("book", source.revision)
        advanceTimeBy(4000)
        assertEquals("doc3", source.saved.latest?.uri)
        assertEquals("doc1", source.saved.previous?.uri)
        assertTrue(source.removed.isEmpty())
    }
}
