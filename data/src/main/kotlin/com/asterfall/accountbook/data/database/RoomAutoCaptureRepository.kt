package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncSessionContext
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.DedupDecision
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.domain.rule.BillSyncIncremental
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.allowedSms
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_EPOCH_ATTEMPTS = 3

@Suppress("TooManyFunctions") // 两组仓储接口必须共用同一串行锁与待提交恢复路径。
class RoomAutoCaptureRepository internal constructor(
    private val currentConfig: suspend () -> AutoCaptureConfig,
    private val calendar: LedgerCalendar,
    private val open: suspend () -> CaptureLedger?
) : AutoCaptureRepository {
    constructor(
        manager: LedgerSessionManager,
        settings: AutoCaptureSettingsRepository,
        calendar: LedgerCalendar,
        syncCopy: suspend (LedgerHandle, Long) -> Unit = { _, _ -> }
    ) : this(settings::strictConfig, calendar, {
        manager.openExistingOnly()?.let { RoomCaptureLedger(manager, it, syncCopy) }
    })

    private val mutex = Mutex()
    private val parser = CaptureMessageParser(calendar)

    // 协调器单飞，两平台共享一次收尾。保存实际写入的会话，不能在收尾时重新开库。
    private var pendingBillCopy: Pair<String, CaptureLedger>? = null

    override suspend fun catchUpCursor(): CaptureCatchUpCursor? = serialized({ null }) {
        val config = currentConfig()
        val ledger = open() ?: return@serialized null
        val now = calendar.nowMillis()
        ledger.withEpoch(now) { epoch ->
            ledger.local(epoch) { progress.configure(epoch, config, now) }
        }
    }

    override suspend fun advanceSms(cursor: CaptureCatchUpCursor, id: Long) = checkCursor(cursor) {
        write(cursor.copy(lastSmsId = id))
    }

    override suspend fun touchActiveNotifications(
        cursor: CaptureCatchUpCursor,
        hashes: Set<String>
    ) = checkCursor(cursor) { touch(cursor.epoch, hashes, calendar.nowMillis()) }

    override suspend fun preSettleExactClaims(cursor: CaptureCatchUpCursor, hashes: Set<String>) =
        checkCursor(cursor) { settle(cursor.epoch, hashes) }

    override suspend fun beginBillSync(
        provider: BillSyncProvider,
        historyStartAt: Long?,
        deepSync: Boolean
    ): BillSyncSessionContext? = serialized({ null }) {
        val ledger = open() ?: return@serialized null
        val epoch = ledger.epoch()
        ledger.local(epoch) {
            val config = currentConfig()
            if (!config.billSyncEnabled) return@local null
            // 仅首次默认起点避开整本替换前的交易；显式补录或已有基线沿用用户选择。
            val start = bills.load(epoch, provider)?.historyStartAt ?: historyStartAt
                ?: maxOf(
                    calendar.today().atStartOfDay().toInstant(ZoneOffset.of("+08:00"))
                        .toEpochMilli(),
                    progress.replacedAt(epoch)
                )
            BillSyncSessionContext(
                UUID.randomUUID().toString(),
                provider,
                epoch,
                config.sourceRevision,
                start,
                deepSync
            )
        }
    }

    override suspend fun loadBillSyncState(provider: BillSyncProvider): BillSyncState? =
        serialized({ null }) {
            val ledger = open() ?: return@serialized null
            val epoch = ledger.epoch()
            ledger.local(epoch) { bills.load(epoch, provider) }
        }

    override suspend fun commitBillSyncState(
        state: BillSyncState,
        session: BillSyncSessionContext
    ): Boolean = serialized({ false }) {
        if (state.provider != session.provider || state.ledgerEpoch != session.expectedEpoch ||
            state.historyStartAt != session.historyStartAt
        ) {
            return@serialized false
        }
        val ledger = open() ?: return@serialized false
        ledger.local(session.expectedEpoch) {
            if (!currentConfig().accepts(session)) return@local false
            currentCoroutineContext().ensureActive()
            bills.write(state)
            true
        }
    }

    override suspend fun ingestBillSync(
        signal: RawCaptureSignal,
        session: BillSyncSessionContext
    ): AutoCaptureOutcome = serialized(::billFailure) {
        val now = calendar.nowMillis()
        val boundary = BillSyncIncremental.effectiveFloor(session, now)
        if (!currentConfig().accepts(session) || signal.timestampMillis < boundary) {
            return@serialized AutoCaptureOutcome.Ignored
        }
        if (signal.channel != session.provider.channel || signal.catchUp != null ||
            signal.stableEventKey?.let(::isSignalHash) != true
        ) {
            return@serialized AutoCaptureOutcome.Ignored
        }
        val entry = parser.parse(signal) ?: return@serialized AutoCaptureOutcome.Ignored
        val ledger = open() ?: throw Rejected(AppError.LEDGER_UNAVAILABLE)
        val epoch = session.expectedEpoch
        // 不走 withEpoch 的重试路径：换库后旧任务不得在新账本重做。
        ledger.reconcile(epoch, now, copyRecovered = false)
        val consumed = signal.consumption(now)
        ledger.withBillLock(epoch) {
            val decision = local(epoch) { decide(epoch, consumed, entry, boundary) }
            val latest = currentConfig()
            currentCoroutineContext().ensureActive()
            val floor = BillSyncIncremental.effectiveFloor(session, calendar.nowMillis())
            if (decision == null || !latest.accepts(session) || signal.timestampMillis < floor) {
                AutoCaptureOutcome.Ignored
            } else {
                withContext(NonCancellable) {
                    applyDecision(epoch, decision, entry, consumed).also {
                        if (it is AutoCaptureOutcome.Saved) pendingBillCopy = epoch to ledger
                    }
                }
            }
        }
    }

    override suspend fun finishBillSync(expectedEpoch: String) = serialized({ Unit }) {
        val (epoch, ledger) = pendingBillCopy ?: return@serialized
        checkEpoch(epoch, expectedEpoch)
        pendingBillCopy = null
        ledger.syncCopy(epoch)
    }

    override suspend fun ingest(signal: RawCaptureSignal) = process(signal, null)

    override suspend fun ingestCatchUp(signal: RawCaptureSignal, expectedEpoch: String) =
        process(signal, expectedEpoch)

    private suspend fun process(
        signal: RawCaptureSignal,
        expectedEpoch: String?
    ): AutoCaptureOutcome = serialized(AutoCaptureOutcome::Failed) {
        val config = currentConfig()
        signal.catchUp?.let { check(it.generation == config.sourceRevision) }
        val source = config.allowed(signal) ?: return@serialized AutoCaptureOutcome.Ignored
        val entry = parser.parse(source) ?: return@serialized AutoCaptureOutcome.Ignored
        val ledger = open() ?: return@serialized if (expectedEpoch == null) {
            AutoCaptureOutcome.Ignored
        } else {
            AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)
        }
        val now = calendar.nowMillis()
        ledger.withEpoch(now) { epoch ->
            if (expectedEpoch != null && epoch != expectedEpoch) {
                throw Rejected(AppError.LEDGER_UNAVAILABLE)
            }
            val boundary = config.sourceSince[signal.channel] ?: 0L
            val consumption = signal.consumption(now)
            val decision = ledger.local(epoch) {
                signal.catchUp?.let {
                    check(
                        it.epoch == epoch && it.generation == progress.cursor(epoch)?.generation
                    )
                }
                decide(epoch, consumption, entry, boundary)
            }
            val latest = currentConfig()
            signal.catchUp?.let { check(it.generation == latest.sourceRevision) }
            if (decision == null || !latest.stillAllowed(signal, boundary)) {
                AutoCaptureOutcome.Ignored
            } else {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    ledger.applyDecision(epoch, decision, entry, consumption)
                }
            }
        }
    }

    override suspend fun resolveEditableTransaction(
        captureEventId: String,
        editToken: String
    ): Long? = serialized({ null }) {
        if (captureEventId.isBlank() || editToken.isBlank()) return@serialized null
        val ledger = open() ?: return@serialized null
        ledger.withEpoch(calendar.nowMillis()) { epoch ->
            val record = ledger.local(epoch) { find(epoch, captureEventId) }
                ?: return@withEpoch null
            if (record.editToken != editToken) return@withEpoch null
            ledger.findTransaction(record.transactionId)?.id
        }
    }

    override suspend fun undoCaptured(captureEventId: String): UndoCaptureResult =
        serialized(UndoCaptureResult::Failed) {
            val ledger =
                open() ?: return@serialized UndoCaptureResult.Failed(AppError.LEDGER_UNAVAILABLE)
            val now = calendar.nowMillis()
            ledger.withEpoch(now) { epoch ->
                val record = ledger.local(epoch) { find(epoch, captureEventId) }
                    ?: return@withEpoch UndoCaptureResult.AlreadyRemoved
                withContext(NonCancellable) {
                    ledger.local(epoch) { save(record.copy(state = CaptureState.PENDING_UNDO)) }
                    val result = ledger.remove(record)
                    when (result) {
                        UndoCaptureResult.Undone -> {
                            ledger.local(epoch) { undo(record, now) }
                            ledger.syncCopy()
                        }

                        UndoCaptureResult.AlreadyRemoved -> ledger.local(epoch) {
                            undo(record, now)
                        }

                        UndoCaptureResult.AlreadyEdited, is UndoCaptureResult.Failed -> {
                            ledger.local(epoch) { save(record.committed()) }
                        }
                    }
                    result
                }
            }
        }

    private companion object {
        fun billFailure(error: AppError) = when (error) {
            AppError.STALE_SESSION, AppError.LEDGER_MISMATCH ->
                AutoCaptureOutcome.Failed(AppError.LEDGER_UNAVAILABLE)

            else -> AutoCaptureOutcome.Failed(error)
        }

        fun AutoCaptureConfig.accepts(session: BillSyncSessionContext) =
            authorized(session.expectedConfigRevision)

        fun AutoCaptureConfig.stillAllowed(signal: RawCaptureSignal, boundary: Long) =
            (sourceSince[signal.channel] ?: 0L) == boundary && allowed(signal) != null

        suspend fun RoomAutoCaptureRepository.checkCursor(
            cursor: CaptureCatchUpCursor,
            action: CaptureProgress.() -> Unit
        ): Boolean = serialized({ false }) {
            val ledger = open() ?: return@serialized false
            val config = currentConfig()
            ledger.local(cursor.epoch) {
                val latest = progress.configure(cursor.epoch, config, calendar.nowMillis())
                (latest == cursor).also { if (it) progress.action() }
            }
        }

        suspend fun <T> CaptureLedger.withEpoch(now: Long, action: suspend (String) -> T): T {
            repeat(MAX_EPOCH_ATTEMPTS) {
                try {
                    val epoch = epoch()
                    reconcile(epoch, now)
                    return action(epoch)
                } catch (_: EpochChanged) {
                    // 丢弃旧决策，重新核对迁移后的待提交记录。
                }
            }
            throw Rejected(AppError.TRANSACTION_CONFLICT)
        }

        suspend fun CaptureLedger.reconcile(
            epoch: String,
            now: Long,
            copyRecovered: Boolean = true
        ) {
            val pending = local(epoch) {
                prune(epoch, now)
                pending(epoch)
            }
            for (record in pending) {
                when (record.state) {
                    CaptureState.PENDING_INSERT -> {
                        val found = findExisting(record)
                        if (found != null) {
                            val committed = record.committed().copy(
                                transactionId = found.id,
                                savedCategoryId = found.categoryId,
                                savedUpdatedAt = found.updatedAt,
                                state = CaptureState.COMMITTED
                            )
                            local(epoch) { save(committed, consumed = record.recovered(now)) }
                            syncCopyIf(copyRecovered)
                        } else {
                            local(epoch) { discard(record) }
                        }
                    }

                    CaptureState.PENDING_UPGRADE -> recoverUpgrade(record, now, copyRecovered)

                    CaptureState.PENDING_UNDO -> {
                        if (findTransaction(record.transactionId) != null) {
                            local(epoch) { save(record.copy(state = CaptureState.COMMITTED)) }
                        } else {
                            local(epoch) { undo(record, now) }
                        }
                    }

                    CaptureState.COMMITTED, CaptureState.UNDONE -> Unit
                }
            }
        }
    }

    private suspend fun <T> serialized(failed: (AppError) -> T, action: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: EpochChanged) {
                    failed(AppError.LEDGER_UNAVAILABLE)
                } catch (rejected: Rejected) {
                    failed(rejected.error)
                } catch (fault: LedgerFault) {
                    failed(fault.problem.error())
                } catch (_: Exception) {
                    failed(AppError.WRITE_FAILED)
                }
            }
        }
}

private fun CaptureHistory.decide(
    epoch: String,
    consumption: Consumption,
    entry: ParsedCapture,
    boundary: Long
): DedupDecision? {
    // 历史账单使用会话起点，不套用实时来源的开启和换库时间。
    if (entry.channel.transport == CaptureSourceTransport.BILL_SYNC) {
        return if (bills.contains(epoch, requireNotNull(entry.stableEventKey))) {
            DedupDecision.SkipDuplicate
        } else {
            matchCandidates(epoch, entry)
        }
    }
    // 页面键只标识实例，户名和流水号可能稍后才出现，必须继续匹配原记录（含撤销）。
    val page = entry.channel.transport == CaptureSourceTransport.ACCESSIBILITY
    return when {
        entry.receivedAtMillis < maxOf(boundary, progress.replacedAt(epoch)) -> null
        !page && consumption.duplicate(progress, epoch) -> DedupDecision.SkipDuplicate
        fingerprintEvent(epoch, entry) != null -> DedupDecision.SkipDuplicate
        else -> matchCandidates(epoch, entry)
    }
}

private fun CaptureHistory.matchCandidates(epoch: String, entry: ParsedCapture): DedupDecision {
    fun resolve(current: ParsedCapture): DedupDecision {
        val committed = candidates(epoch, current)
        val undone = candidates(epoch, current, CaptureState.UNDONE)
        if (current.legacyNotificationKey != null) {
            val legacy = legacyNotification(epoch, current, committed + undone)
            if (legacy != null) {
                return if (legacy.state == CaptureState.UNDONE) {
                    DedupDecision.ConsumeUndone(legacy.candidate)
                } else {
                    DedupDecision.MergeSkip(legacy.candidate)
                }
            }
        }
        return CaptureDedupPolicy.decide(
            current,
            false,
            committed.map { it.candidate },
            undone.map { it.candidate }
        )
    }

    val decision = resolve(entry)
    if (entry.channel.transport != CaptureSourceTransport.ACCESSIBILITY ||
        entry.tradeRefs.isEmpty() || decision !is DedupDecision.Merge
    ) {
        return decision
    }
    // 补全帧可能晚于原付款一分钟；只允许原付款窗口内的强标识触发额外归并。
    val original = decision.candidate
    val samePage = entry.stableEventKey in original.eventKeys
    return if (samePage && original.capturedAt != entry.timestampMillis) {
        resolve(entry.copy(timestampMillis = original.capturedAt)) as? DedupDecision.Consolidate
            ?: decision
    } else {
        decision
    }
}

// v6 的无时间键只在原交易候选窗口内有效，不能用会被补读或撤销刷新的 seen_at 代替投递时间。
private fun CaptureHistory.legacyNotification(
    epoch: String,
    entry: ParsedCapture,
    records: List<CaptureRecord>
): CaptureRecord? {
    val key = entry.legacyNotificationKey ?: return null
    val stored = records.find {
        val window = CaptureDedupPolicy.windowMillis(entry.channel, it.candidate.channel)
        it.candidate.capturedAt in captureWindow(entry.timestampMillis, window) &&
            entry.channel in it.candidate.mergedChannels && key in it.candidate.eventKeys
    }
    val fingerprint = entry.legacyExactFingerprint
    return if (stored != null || records.isEmpty() || fingerprint == null) {
        stored
    } else {
        val event = fingerprintEvent(epoch, entry.copy(exactFingerprint = fingerprint))
        records.find { it.eventId == event }
    }
}

private suspend fun CaptureLedger.syncCopyIf(enabled: Boolean) {
    if (enabled) syncCopy()
}

private suspend fun CaptureLedger.recoverUpgrade(
    record: CaptureRecord,
    now: Long,
    copyRecovered: Boolean
) {
    val target = record.upgraded()
    val row = findTransaction(record.transactionId)
    if (row != null && target.matches(row)) {
        val pending = requireNotNull(record.pendingUpgrade)
        val consumed = Consumption(
            pending.eventKey?.takeIf(::isSignalHash),
            record.pendingClaim,
            now,
            billProvider = pending.channel.billProvider
        )
        local(record.epoch) { save(target, pending.fingerprint, consumed) }
        syncCopyIf(copyRecovered)
    } else {
        // 未提交或已被手动修改：保留原快照，不消费未完成升级的指纹。
        local(record.epoch) { save(record.committed()) }
    }
}

private suspend fun CaptureLedger.applyDecision(
    epoch: String,
    decision: DedupDecision,
    entry: ParsedCapture,
    consumed: Consumption
): AutoCaptureOutcome = when (decision) {
    DedupDecision.SkipDuplicate -> {
        local(epoch) { progress.mark(epoch, consumed) }
        AutoCaptureOutcome.DuplicateSkipped
    }

    DedupDecision.InsertNew -> {
        val result = insert(epoch, entry, consumed)
        local(epoch) { save(result, consumed = consumed) }
        syncCopyIf(consumed.billProvider == null)
        result.saved(false)
    }

    is DedupDecision.Merge -> merge(epoch, decision, entry, consumed)

    is DedupDecision.Consolidate -> consolidate(epoch, decision, entry, consumed)
}

private suspend fun CaptureLedger.consolidate(
    epoch: String,
    decision: DedupDecision.Consolidate,
    entry: ParsedCapture,
    consumed: Consumption
): AutoCaptureOutcome {
    val (page, bank) = local(epoch) {
        fun record(id: String) = find(epoch, id)
            ?: requireNotNull(find(epoch, id, CaptureState.UNDONE))
        record(decision.page.captureEventId) to record(decision.reference.captureEventId)
    }
    // 先选撤销快照或已有真实户名的记录；写锁内发现待删行被手改时，反向尝试归并。
    var survivor = if (page.preferredOver(bank)) page else bank
    var extra = if (survivor == page) bank else page
    var result = if (extra.state == CaptureState.UNDONE) {
        UndoCaptureResult.AlreadyRemoved
    } else {
        remove(extra)
    }
    if (result == UndoCaptureResult.AlreadyEdited && survivor.state == CaptureState.COMMITTED) {
        val edited = extra
        extra = survivor
        survivor = edited
        result = remove(extra)
    }
    if (result is UndoCaptureResult.Failed) return AutoCaptureOutcome.Failed(result.error)
    val absorbed = extra.takeUnless { result == UndoCaptureResult.AlreadyEdited }
    val updated = saveConsolidation(survivor, absorbed, entry, consumed)
    if (consumed.billProvider == null && (result == UndoCaptureResult.Undone || updated != null)) {
        syncCopy()
    }
    return updated?.saved(true) ?: AutoCaptureOutcome.DuplicateSkipped
}

private suspend fun CaptureLedger.merge(
    epoch: String,
    decision: DedupDecision.Merge,
    entry: ParsedCapture,
    consumed: Consumption
): AutoCaptureOutcome {
    val state = if (decision is DedupDecision.ConsumeUndone) {
        CaptureState.UNDONE
    } else {
        CaptureState.COMMITTED
    }
    val original = local(epoch) { find(epoch, decision.candidate.captureEventId, state) }
        ?: return AutoCaptureOutcome.Ignored
    val updated = if (decision is DedupDecision.UpgradeMerchant) {
        upgrade(original, entry, consumed)
    } else {
        null
    }
    val merged = updated ?: original.merged(entry)
    local(epoch) { save(merged, entry.fingerprint(), consumed) }
    syncCopyIf(updated != null && consumed.billProvider == null)
    return if (updated != null) merged.saved(true) else AutoCaptureOutcome.DuplicateSkipped
}

private fun AutoCaptureConfig.allowedSmsNotification(signal: RawCaptureSignal): RawCaptureSignal? {
    val unknownSender = signal.independentSender &&
        BankCatalog.matchSmsNotification(signal.title, "", customSmsSenders) == null
    if (!bankSmsNotificationEnabled || unknownSender) {
        return null
    }
    return BankCatalog.matchSmsNotification(signal.title, signal.body, customSmsSenders)?.let {
        signal.copy(sourceKey = it.senderKey.orEmpty(), bankCode = it.bankCode)
    }
}

private val RawCaptureSignal.livePage: RawCaptureSignal?
    get() {
        val pkg = when (channel) {
            CaptureChannel.ALIPAY_ACCESSIBILITY_V2 -> "com.eg.android.AlipayGphone"
            CaptureChannel.WECHAT_ACCESSIBILITY_PAGE -> "com.tencent.mm"
            else -> return null
        }
        return copy(bankCode = null).takeIf {
            sourceKey == pkg && structured != null && catchUp == null
        }
    }

private fun AutoCaptureConfig.allowed(signal: RawCaptureSignal): RawCaptureSignal? {
    val notification = signal.channel.transport == CaptureSourceTransport.NOTIFICATION
    if (!masterEnabled || (notification && !notificationListenerEnabled)) return null
    return when (signal.channel) {
        CaptureChannel.ALIPAY_ACCESSIBILITY_V2 -> signal.livePage.takeIf { alipayPageEnabled }

        CaptureChannel.WECHAT_BILL_SYNC,
        CaptureChannel.ALIPAY_BILL_SYNC -> null

        CaptureChannel.WECHAT_ACCESSIBILITY_PAGE -> signal.livePage.takeIf { wechatPageEnabled }

        CaptureChannel.BANK_SMS -> allowedSms(signal)

        CaptureChannel.BANK_SMS_NOTIFICATION -> allowedSmsNotification(signal)

        CaptureChannel.BANK_APP_NOTIFICATION -> {
            val bank = BankCatalog.matchPackage(signal.sourceKey)
            signal.copy(bankCode = bank?.code).takeIf {
                bankAppNotificationEnabled && bank != null
            }
        }

        CaptureChannel.WECHAT_NOTIFICATION -> signal.copy(bankCode = null).takeIf {
            wechatNotificationEnabled
        }

        CaptureChannel.ALIPAY_NOTIFICATION -> signal.copy(bankCode = null).takeIf {
            alipayNotificationEnabled
        }
    }
}
