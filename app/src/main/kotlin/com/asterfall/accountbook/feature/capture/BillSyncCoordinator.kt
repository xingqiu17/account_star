package com.asterfall.accountbook.feature.capture

import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.BillSyncRepository
import com.asterfall.accountbook.domain.rule.BillSyncPatrol
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.time.ZoneOffset
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class SyncStage {
    IDLE,
    PREPARING,
    CHOOSE,
    RUNNING,
    COMPLETE,
    PARTIAL,
    STOPPED,
    TIMEOUT
}

internal data class SyncProgress(
    val stage: SyncStage = SyncStage.IDLE,
    val provider: BillSyncProvider? = null,
    val pages: Int = 0,
    val saved: Int = 0,
    val duplicates: Int = 0,
    val failed: Int = 0
) {
    val busy get() = stage in SyncStage.PREPARING..SyncStage.RUNNING
}

internal fun interface BillBatch {
    suspend fun run(block: suspend BillScreen.() -> Unit)
}

private class SyncRun(val id: String = UUID.randomUUID().toString()) {
    val choice = CompletableDeferred<Boolean>()
    lateinit var job: Job
    var notified = false
    var stopped = false
}

@Singleton
internal class BillSyncCoordinator(
    private val repository: BillSyncRepository,
    private val calendar: LedgerCalendar,
    private val epoch: suspend () -> String?,
    private val device: () -> BillBatch?,
    private val notice: (String, SyncProgress) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    @Inject
    constructor(
        repository: AutoCaptureRepository,
        calendar: LedgerCalendar,
        alerts: BillSyncAlerts
    ) :
        this(
            repository,
            calendar,
            { repository.catchUpCursor()?.epoch },
            { BillAccessibilityService.batch },
            alerts::show
        )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(SyncProgress())
    val progress = mutable.asStateFlow()
    private var active: SyncRun? = null

    // 所有入口都在主线程；弹窗等待与执行共用同一个单飞令牌，不依赖页面生命周期。
    fun start(provider: BillSyncProvider?, deep: Boolean) {
        if (active != null) return
        val run = SyncRun()
        active = run
        mutable.value = SyncProgress(SyncStage.PREPARING)
        run.job = scope.launch(start = CoroutineStart.LAZY) {
            val result = runCatching {
                val batch = checkNotNull(device())
                val providers = provider?.let { listOf(it) } ?: BillSyncProvider.entries
                val sessions = prepare(run, providers, deep)
                withTimeoutOrNull(TIMEOUT) {
                    mutable.value = SyncProgress(SyncStage.RUNNING, providers.first())
                    run.notified = true
                    withContext(io) { runCatching { notice(run.id, mutable.value) } }
                    try {
                        batch.run {
                            sessions.forEach { (session, previous) ->
                                synchronize(session, previous)
                            }
                        }
                    } finally {
                        if (mutable.value.saved > 0) {
                            withContext(NonCancellable + io) {
                                repository.finishBillSync(sessions.first().first.expectedEpoch)
                            }
                        }
                    }
                    SyncStage.COMPLETE
                } ?: SyncStage.TIMEOUT
            }
            val stage = when {
                run.stopped -> SyncStage.STOPPED
                result.exceptionOrNull() is TimeoutCancellationException -> SyncStage.TIMEOUT
                else -> result.getOrDefault(SyncStage.PARTIAL)
            }
            val summary = mutable.value.copy(stage = stage)
            withContext(NonCancellable) {
                if (run.notified) withContext(io) { runCatching { notice(run.id, summary) } }
                mutable.value = summary
                active = null
            }
        }
        run.job.start()
    }

    fun choose(month: Boolean) {
        if (mutable.value.stage == SyncStage.CHOOSE) active?.choice?.complete(month)
    }

    fun stop(id: String? = null) {
        val run = active ?: return
        if (id == null || id == run.id) {
            run.stopped = true
            run.job.cancel()
        }
    }

    private suspend fun prepare(
        run: SyncRun,
        providers: List<BillSyncProvider>,
        deep: Boolean
    ): List<Pair<BillSyncSessionContext, BillSyncState?>> {
        val ledger = withContext(io) { checkNotNull(epoch()) }
        val states =
            withContext(io) { providers.associateWith { repository.loadBillSyncState(it) } }
        val month = if (states.containsValue(null)) {
            mutable.value = SyncProgress(SyncStage.CHOOSE)
            run.choice.await()
        } else {
            false
        }
        mutable.value = SyncProgress(SyncStage.PREPARING)
        return withContext(io) {
            val first = calendar.today().withDayOfMonth(1).atStartOfDay()
                .toInstant(ZoneOffset.of("+08:00")).toEpochMilli()
            states.map { (provider, previous) ->
                val start = first.takeIf { month && previous == null }
                val session = checkNotNull(repository.beginBillSync(provider, start, deep))
                check(session.expectedEpoch == ledger)
                session to previous
            }.also { sessions ->
                check(sessions.map { it.first.expectedConfigRevision }.distinct().size == 1)
            }
        }
    }

    private suspend fun BillScreen.synchronize(
        session: BillSyncSessionContext,
        previous: BillSyncState?
    ) {
        mutable.value = mutable.value.copy(provider = session.provider, pages = 0)
        open(session)
        val now = calendar.nowMillis()
        val patrol = BillSyncPatrol(session, previous, now)
        scan(session.provider, patrol, io, now) { pages ->
            mutable.value = mutable.value.copy(pages = pages)
        }
        verify()
        val result = withContext(io) { patrol.result() }
        for (signal in result.signals) {
            currentCoroutineContext().ensureActive()
            verify()
            withContext(io) {
                val outcome = repository.ingestBillSync(signal, session)
                // 在返回主线程前记下已提交结果，停止恰好发生在切换调度器时仍会同步副本。
                val before = mutable.value
                mutable.value = when (outcome) {
                    is AutoCaptureOutcome.Saved -> before.copy(saved = before.saved + 1)

                    AutoCaptureOutcome.DuplicateSkipped ->
                        before.copy(duplicates = before.duplicates + 1)

                    else -> before.copy(failed = before.failed + 1)
                }
            }
            check(mutable.value.failed == 0)
        }
        verify()
        check(!result.partial)
        withContext(io) {
            val state = checkNotNull(patrol.stateToCommit(mutable.value.failed, aborted = false))
            check(repository.commitBillSyncState(state, session))
        }
    }

    private companion object {
        const val TIMEOUT = 180_000L
    }
}
