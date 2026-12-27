package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.CaptureDiagnosticEvent
import com.asterfall.accountbook.domain.model.CaptureDiagnostics
import com.asterfall.accountbook.domain.model.SelfTestOutcome
import com.asterfall.accountbook.domain.repository.CaptureDiagnosticsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureSelfTestCoordinatorTest {
    private val tokens = mutableListOf<String>()
    private val events = mutableListOf<CaptureDiagnosticEvent>()
    private val connection = ListenerConnection<Any>().apply { connect(Any()) }
    private var cancellations = 0
    private val diagnostics = object : CaptureDiagnosticsRepository {
        override var clearEpoch = 0L
        override fun observe() = flowOf(CaptureDiagnostics())
        override suspend fun record(event: CaptureDiagnosticEvent, atMillis: Long, epoch: Long) {
            if (epoch == clearEpoch) events.add(event)
        }

        override suspend fun clear() {
            clearEpoch++
            events.clear()
        }
    }

    private fun TestScope.coordinator(block: SelfTestOutcome? = null) = CaptureSelfTestCoordinator(
        this,
        connection,
        diagnostics,
        {
            tokens.add(it)
            block
        },
        { cancellations++ }
    )

    @Test
    fun blockedBeforeDeliveryIsNotATimeout() = runTest {
        val denied = SelfTestOutcome.BLOCKED_PERMISSION
        assertEquals(denied, selfTestBlock(false, true, true, true))
        assertEquals(denied, selfTestBlock(true, false, true, true))
        assertEquals(SelfTestOutcome.BLOCKED_CHANNEL, selfTestBlock(true, true, false, true))
        assertEquals(SelfTestOutcome.NOT_CONNECTED, selfTestBlock(true, true, true, false))
        assertEquals(null, selfTestBlock(true, true, true, true))
        val coordinator = coordinator(denied)
        coordinator.start()
        runCurrent()
        assertEquals(listOf(denied), events)
        assertFalse(coordinator.running.value)
        assertEquals(0, cancellations)
    }

    @Test
    fun ownTestTagAlwaysBypassesBusinessEvenWithMissingOrStaleToken() = runTest {
        val coordinator = coordinator()
        var business = 0
        fun posted(token: String?) {
            if (coordinator.intercept(true, TEST_TAG) { token }) return
            business++
        }
        posted(null)
        coordinator.start()
        coordinator.start()
        runCurrent()
        val token = tokens.single()
        assertFalse(coordinator.intercept(false, TEST_TAG) { error("其他包不读令牌") })
        assertFalse(coordinator.intercept(true, null) { error("普通通知不读令牌") })
        posted(null)
        posted("expired")
        assertTrue(events.isEmpty())
        posted(token)
        posted(token)
        runCurrent()
        assertEquals(0, business)
        assertEquals(listOf(SelfTestOutcome.PASSED), events)
        assertEquals(1, cancellations)
    }

    @Test
    fun oldTimeoutAndLateDeliveryCannotSettleOrCancelNewTest() = runTest {
        val coordinator = coordinator()
        coordinator.start()
        advanceTimeBy(1_000)
        coordinator.intercept(true, TEST_TAG) { tokens.first() }
        coordinator.start()
        runCurrent()
        assertEquals(1, tokens.size)
        coordinator.start()
        advanceTimeBy(5_001)
        assertTrue(coordinator.running.value)
        assertEquals(2, tokens.size)
        assertEquals(1, cancellations)
        coordinator.intercept(true, TEST_TAG) { tokens.first() }
        advanceTimeBy(999)
        runCurrent()
        coordinator.intercept(true, TEST_TAG) { tokens.last() }
        runCurrent()
        assertEquals(listOf(SelfTestOutcome.PASSED, SelfTestOutcome.TIMEOUT), events)
        assertEquals(2, cancellations)
    }

    @Test
    fun replacementServiceCannotPassTestAndClearInvalidatesPendingWrite() = runTest {
        val coordinator = coordinator()
        coordinator.start()
        runCurrent()
        connection.connect(Any())
        assertTrue(coordinator.intercept(true, TEST_TAG) { tokens.single() })
        assertTrue(coordinator.running.value)
        diagnostics.clear()
        advanceTimeBy(6_001)
        assertTrue(events.isEmpty())
        assertEquals(1, cancellations)
    }
}
