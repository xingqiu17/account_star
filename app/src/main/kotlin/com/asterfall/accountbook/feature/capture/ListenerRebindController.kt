package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.ReconnectOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal enum class RebindMode { INITIAL, RECOVERY, MANUAL }
internal enum class RebindPhase { IDLE, CONNECTING, RECONNECTING, COOLDOWN, FAILED, NO_ACCESS }
internal enum class RebindGate { DISABLED, NO_ACCESS, ALLOWED }

private val backoff = listOf(2_000L, 6_000L, 15_000L)
private const val RESPONSE_WINDOW = 2_000L
private const val COOLDOWN = 30_000L

internal class ListenerRebindController(
    private val scope: CoroutineScope,
    private val connection: ListenerConnection<*>,
    private val check: suspend (RebindMode) -> RebindGate,
    private val request: () -> Unit,
    private val elapsed: () -> Long,
    private val report: (ReconnectOutcome, Long) -> Unit
) {
    private val state = MutableStateFlow(RebindPhase.IDLE)
    val phase = state.asStateFlow()
    private var flight: Job? = null
    private var cooldownUntil = 0L
    private var pendingEpoch: Long? = null

    @Synchronized
    fun start(mode: RebindMode, generation: Long, epoch: Long): Job? = when {
        connection.generation != generation || connection.current != null -> null
        elapsed() < cooldownUntil -> null
        flight?.isActive == true -> flight
        else -> launchFlight(mode, generation, epoch)
    }

    private fun launchFlight(mode: RebindMode, generation: Long, epoch: Long): Job {
        state.value = if (mode == RebindMode.INITIAL) {
            RebindPhase.CONNECTING
        } else {
            RebindPhase.RECONNECTING
        }
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val automatic = mode != RebindMode.MANUAL
            val waits = if (automatic) backoff else listOf(0L)
            val job = coroutineContext.job
            var outcome = ReconnectOutcome.TIMEOUT
            for (wait in waits) {
                delay(wait)
                val gate = check(mode)
                synchronized(this@ListenerRebindController) {
                    // 读取配置期间可能已关闭又开启，同一服务代次也要区分不同飞行。
                    if (flight !== job || connection.generation != generation) return@launch
                    if (gate != RebindGate.ALLOWED) {
                        denied(gate)
                        return@launch
                    }
                    if (automatic) pendingEpoch = epoch
                    outcome = attempt()
                    if (outcome == ReconnectOutcome.NO_ACCESS) return@launch
                }
            }
            delay(RESPONSE_WINDOW)
            synchronized(this@ListenerRebindController) {
                if (flight === job && connection.generation == generation) {
                    finish(outcome, automatic)
                }
            }
        }
        flight = task
        task.start()
        return task
    }

    private fun attempt(): ReconnectOutcome = try {
        request()
        ReconnectOutcome.TIMEOUT
    } catch (_: SecurityException) {
        denied(RebindGate.NO_ACCESS)
        ReconnectOutcome.NO_ACCESS
    } catch (_: IllegalStateException) {
        ReconnectOutcome.FAILED
    }

    private fun denied(gate: RebindGate) {
        if (gate == RebindGate.NO_ACCESS) {
            complete(ReconnectOutcome.NO_ACCESS)
            state.value = RebindPhase.NO_ACCESS
        } else {
            stop()
        }
    }

    private fun finish(result: ReconnectOutcome, automatic: Boolean) {
        complete(result)
        if (automatic) {
            cooldownUntil = elapsed() + COOLDOWN
            state.value = RebindPhase.COOLDOWN
            scope.launch {
                delay(COOLDOWN)
                synchronized(this@ListenerRebindController) {
                    if (elapsed() >= cooldownUntil) {
                        state.compareAndSet(RebindPhase.COOLDOWN, RebindPhase.FAILED)
                    }
                }
            }
        } else {
            state.value = RebindPhase.FAILED
        }
    }

    private fun complete(result: ReconnectOutcome) {
        pendingEpoch?.let { report(result, it) }
        pendingEpoch = null
    }

    @Synchronized
    fun connected(generation: Long) {
        if (generation != connection.generation) return
        complete(ReconnectOutcome.CONNECTED)
        cooldownUntil = 0L
        stop()
    }

    @Synchronized
    fun stop() {
        flight?.cancel()
        flight = null
        pendingEpoch = null
        if (elapsed() >= cooldownUntil) state.value = RebindPhase.IDLE
    }
}
