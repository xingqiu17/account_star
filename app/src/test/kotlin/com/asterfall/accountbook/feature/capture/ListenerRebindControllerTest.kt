package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.ReconnectOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListenerRebindControllerTest {
    private val connection = ListenerConnection<Any>()
    private val requests = mutableListOf<Long>()
    private val results = mutableListOf<Pair<ReconnectOutcome, Long>>()
    private var gate = RebindGate.ALLOWED
    private val enabled =
        AutoCaptureConfig(masterEnabled = true, notificationListenerEnabled = true)

    private fun TestScope.controller() = ListenerRebindController(
        this,
        connection,
        { gate },
        { requests.add(currentTime) },
        { currentTime },
        { result, epoch -> results.add(result to epoch) }
    )

    @Test
    fun fiveStatesPrioritizeAccessAndActualConnectionOverAttempts() {
        val status = CaptureStatus(true, false, false, false, false)
        for (phase in RebindPhase.entries) {
            val trying = status.copy(phase = phase)
            val bound = trying.copy(connected = true)
            assertEquals(
                ListenerConnectionState.NO_ACCESS,
                bound.copy(access = false).connectionState
            )
            assertEquals(ListenerConnectionState.CONNECTED, bound.connectionState)
            val expected = when (phase) {
                RebindPhase.CONNECTING -> ListenerConnectionState.CONNECTING
                RebindPhase.RECONNECTING -> ListenerConnectionState.RECONNECTING
                else -> ListenerConnectionState.ERROR_CHECK_SETTINGS
            }
            assertEquals(expected, trying.connectionState)
            val sms = enabled.copy(bankSmsEnabled = true, customSmsSenders = setOf("123"))
            assertEquals(R.string.capture_ready, trying.copy(sms = true).summary(sms))
        }
    }

    @Test
    fun staleInstanceCannotDisconnectOrRetryOverANewGeneration() = runTest {
        val first = Any()
        val second = Any()
        val old = connection.connect(first)
        assertEquals(old + 1, connection.connect(second))
        assertFalse(connection.acceptsConnection(old))
        assertFalse(connection.disconnect(first))
        assertEquals(old + 1, connection.generation)
        assertTrue(connection.disconnect(second))
        assertEquals(old + 2, connection.generation)
        assertFalse(connection.acceptsConnection(old))
        assertTrue(connection.acceptsConnection(old + 1))
        assertNull(controller().start(RebindMode.RECOVERY, old, 0))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun concurrentTriggersShareOneRetryBudgetThenCooldownBlocksManual() = runTest {
        val controller = controller()
        val job = controller.start(RebindMode.INITIAL, 0, 8)
        assertEquals(RebindPhase.CONNECTING, controller.phase.value)
        for (mode in RebindMode.entries) assertSame(job, controller.start(mode, 0, 9))
        advanceTimeBy(25_001)
        assertEquals(listOf(2_000L, 8_000L, 23_000L), requests)
        assertEquals(listOf(ReconnectOutcome.TIMEOUT to 8L), results)
        assertEquals(RebindPhase.COOLDOWN, controller.phase.value)
        advanceTimeBy(29_998)
        assertNull(controller.start(RebindMode.MANUAL, 0, 9))
        advanceTimeBy(1)
        controller.start(RebindMode.MANUAL, 0, 9)
        runCurrent()
        assertEquals(55_000L, requests.last())
        assertEquals(RebindPhase.RECONNECTING, controller.phase.value)
        advanceTimeBy(2_001)
        assertEquals(RebindPhase.FAILED, controller.phase.value)
        assertEquals(1, results.size)
    }

    @Test
    fun successCancelsBackoffAndResetsCooldownWithoutStaleCallback() = runTest {
        val controller = controller()
        controller.start(RebindMode.RECOVERY, 0, 1)
        advanceTimeBy(2_001)
        val service = Any()
        controller.connected(connection.connect(service))
        advanceTimeBy(25_000)
        assertEquals(listOf(2_000L), requests)
        assertEquals(listOf(ReconnectOutcome.CONNECTED to 1L), results)
        connection.disconnect(service)
        controller.start(RebindMode.RECOVERY, connection.generation, 2)
        controller.connected(1)
        advanceTimeBy(25_001)
        assertEquals(RebindPhase.COOLDOWN, controller.phase.value)
        controller.connected(connection.connect(service))
        connection.disconnect(service)
        controller.start(RebindMode.MANUAL, connection.generation, 3)
        runCurrent()
        assertEquals(5, requests.size)
    }

    @Test
    fun everyAttemptRechecksSwitchesAccessAndGeneration() = runTest {
        val controller = controller()
        controller.start(RebindMode.RECOVERY, 0, 0)
        gate = RebindGate.DISABLED
        advanceTimeBy(2_001)
        assertEquals(RebindPhase.IDLE, controller.phase.value)
        controller.start(RebindMode.RECOVERY, 0, 0)
        gate = RebindGate.NO_ACCESS
        advanceTimeBy(2_001)
        assertEquals(RebindPhase.NO_ACCESS, controller.phase.value)
        gate = RebindGate.ALLOWED
        controller.start(RebindMode.RECOVERY, 0, 0)
        connection.connect(Any())
        advanceTimeBy(2_001)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun revokedAccessDuringBackoffAbortsTheRemainingAttempts() = runTest {
        val controller = controller()
        controller.start(RebindMode.RECOVERY, 0, 7)
        advanceTimeBy(2_001)
        gate = RebindGate.NO_ACCESS
        advanceTimeBy(25_000)
        assertEquals(listOf(2_000L), requests)
        assertEquals(listOf(ReconnectOutcome.NO_ACCESS to 7L), results)
        assertEquals(RebindPhase.NO_ACCESS, controller.phase.value)
    }

    @Test
    fun lateCheckCannotUseTheNextFlightAfterSwitchOffAndOn() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val controller = ListenerRebindController(
            this,
            connection,
            { mode ->
                if (mode == RebindMode.RECOVERY) withContext(NonCancellable) { blocked.await() }
                RebindGate.ALLOWED
            },
            { requests.add(currentTime) },
            { currentTime },
            { _, _ -> }
        )
        controller.start(RebindMode.RECOVERY, 0, 0)
        advanceTimeBy(2_001)
        controller.stop()
        controller.start(RebindMode.MANUAL, 0, 0)
        blocked.complete(Unit)
        runCurrent()
        assertEquals(listOf(2_001L), requests)
    }

    @Test
    fun keepAliveOffCancelsBothWorkKindsOnEveryEntry() {
        val all = enabled.copy(keepAliveEnabled = true)
        val disabled = listOf(
            enabled,
            all.copy(masterEnabled = false),
            all.copy(notificationListenerEnabled = false)
        )
        for (config in disabled) {
            assertEquals(WorkAction.CANCEL, config.workAction(sync = true, delayed = false))
            assertEquals(WorkAction.CANCEL, config.workAction(sync = false, delayed = true))
            assertEquals(WorkAction.CANCEL, config.workAction(sync = false, delayed = false))
        }
        assertEquals(WorkAction.PERIODIC, all.workAction(sync = true, delayed = false))
        assertEquals(WorkAction.DELAYED, all.workAction(sync = false, delayed = true))
    }

    @Test
    fun liveSourceRequiresEnabledChannelAndOpeningBoundary() {
        val channel = CaptureChannel.WECHAT_NOTIFICATION
        val config = enabled.copy(
            wechatNotificationEnabled = true,
            sourceSince = mapOf(channel to 20L)
        )
        assertTrue(config.validSource(channel, 20))
        assertFalse(config.validSource(channel, 19))
        assertFalse(config.copy(masterEnabled = false).validSource(channel, 21))
        assertFalse(config.copy(notificationListenerEnabled = false).validSource(channel, 21))
        assertFalse(config.copy(wechatNotificationEnabled = false).validSource(channel, 21))
        assertFalse(config.validSource(CaptureChannel.BANK_SMS, 21))
    }
}
