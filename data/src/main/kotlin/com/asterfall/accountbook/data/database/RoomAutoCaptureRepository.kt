package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupDecision
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.repository.AutoCaptureRepository
import com.asterfall.accountbook.domain.repository.AutoCaptureSettingsRepository
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.rule.BankCatalog
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy
import com.asterfall.accountbook.domain.rule.CaptureMessageParser
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_EPOCH_ATTEMPTS = 3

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
    ) : this(settings::currentConfig, calendar, {
        manager.openExistingOnly()?.let { RoomCaptureLedger(manager, it, syncCopy) }
    })

    private val mutex = Mutex()
    private val parser = CaptureMessageParser(calendar)

    override suspend fun ingest(signal: RawCaptureSignal): AutoCaptureOutcome =
        serialized(AutoCaptureOutcome::Failed) {
            val source = currentConfig().allowed(signal)
                ?: return@serialized AutoCaptureOutcome.Ignored
            val entry = parser.parse(source) ?: return@serialized AutoCaptureOutcome.Ignored
            val ledger = open() ?: return@serialized AutoCaptureOutcome.Ignored
            val now = calendar.nowMillis()
            ledger.withEpoch(now) { epoch ->
                val decision = ledger.local(epoch) {
                    val matched = exact(epoch, entry, now)
                    val rows = if (matched) emptyList() else candidates(epoch, entry)
                    CaptureDedupPolicy.decide(entry, matched, rows.map { it.candidate })
                }
                if (currentConfig().allowed(signal) == null) {
                    AutoCaptureOutcome.Ignored
                } else {
                    withContext(NonCancellable) {
                        ledger.applyDecision(epoch, decision, entry, now)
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

    private suspend fun <T> CaptureLedger.withEpoch(now: Long, action: suspend (String) -> T): T {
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

    private suspend fun CaptureLedger.reconcile(epoch: String, now: Long) {
        val pending = local(epoch) {
            prune(epoch, now)
            pending(epoch)
        }
        for (record in pending) {
            when (record.state) {
                CaptureState.PENDING_INSERT -> {
                    val found = findExisting(record)
                    if (found != null) {
                        val committed = record.copy(
                            transactionId = found.id,
                            savedCategoryId = found.categoryId,
                            savedUpdatedAt = found.updatedAt,
                            state = CaptureState.COMMITTED
                        )
                        local(epoch) { save(committed) }
                        syncCopy()
                    } else {
                        local(epoch) { discard(record) }
                    }
                }

                CaptureState.PENDING_UPGRADE -> recoverUpgrade(record)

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

    private suspend fun CaptureLedger.recoverUpgrade(record: CaptureRecord) {
        val target = record.upgraded()
        val row = findTransaction(record.transactionId)
        if (row != null && target.matches(row)) {
            local(record.epoch) { save(target, requireNotNull(record.pendingUpgrade).fingerprint) }
            syncCopy()
        } else {
            // 未提交或已被手动修改：保留原快照，不消费未完成升级的指纹。
            local(record.epoch) { save(record.committed()) }
        }
    }

    private suspend fun CaptureLedger.applyDecision(
        epoch: String,
        decision: DedupDecision,
        entry: ParsedCapture,
        now: Long
    ): AutoCaptureOutcome = when (decision) {
        DedupDecision.SkipDuplicate -> AutoCaptureOutcome.DuplicateSkipped

        DedupDecision.InsertNew -> insertTwoPhase(epoch, entry, now)

        is DedupDecision.MergeSkip -> merge(epoch, decision.candidate.captureEventId, entry, null)

        is DedupDecision.UpgradeMerchant ->
            merge(epoch, decision.candidate.captureEventId, entry, now)
    }

    private suspend fun CaptureLedger.insertTwoPhase(
        epoch: String,
        entry: ParsedCapture,
        now: Long
    ): AutoCaptureOutcome {
        val result = insert(epoch, entry, now)
        local(epoch) { save(result) }
        syncCopy()
        return result.saved(false)
    }

    private suspend fun CaptureLedger.merge(
        epoch: String,
        event: String,
        entry: ParsedCapture,
        now: Long?
    ): AutoCaptureOutcome {
        val original = local(epoch) { find(epoch, event) } ?: return AutoCaptureOutcome.Ignored
        val updated = now?.let { upgrade(original, entry, it) }
        val merged = updated ?: original.copy(
            candidate = original.candidate.merged(
                entry.channel,
                entry.bankCode,
                entry.senderKey,
                entry.stableEventKey
            )
        )
        local(epoch) { save(merged, entry.fingerprint()) }
        if (updated != null) syncCopy()
        return if (updated != null) merged.saved(true) else AutoCaptureOutcome.DuplicateSkipped
    }

    private suspend fun <T> serialized(failed: (AppError) -> T, action: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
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

private fun CaptureRecord.saved(upgraded: Boolean) = AutoCaptureOutcome.Saved(
    eventId,
    transactionId,
    candidate.type,
    candidate.amountFen,
    savedName,
    upgraded,
    editToken
)

private fun AutoCaptureConfig.allowedSms(signal: RawCaptureSignal): RawCaptureSignal? {
    if (!bankSmsEnabled || (selectedBankCodes.isEmpty() && customSmsSenders.isEmpty())) return null
    val sender = BankCatalog.normalizeSender(signal.sourceKey)
    val code = BankCatalog.matchSms(signal.sourceKey, signal.body)?.code
    val custom = BankCatalog.isValidCustomSender(sender) &&
        customSmsSenders.any { BankCatalog.normalizeSender(it) == sender }
    return signal.copy(bankCode = code).takeIf { custom || code in selectedBankCodes }
}

private fun AutoCaptureConfig.allowedSmsNotification(signal: RawCaptureSignal): RawCaptureSignal? {
    if (!notificationListenerEnabled || !bankSmsNotificationEnabled) return null
    return BankCatalog.matchSmsNotification(signal.title, signal.body, customSmsSenders)?.let {
        signal.copy(sourceKey = it.senderKey.orEmpty(), bankCode = it.bankCode)
    }
}

private fun AutoCaptureConfig.allowed(signal: RawCaptureSignal): RawCaptureSignal? {
    if (!masterEnabled) return null
    return when (signal.channel) {
        CaptureChannel.BANK_SMS -> allowedSms(signal)

        CaptureChannel.BANK_SMS_NOTIFICATION -> allowedSmsNotification(signal)

        CaptureChannel.BANK_APP_NOTIFICATION -> {
            val bank = BankCatalog.matchPackage(signal.sourceKey)
            signal.copy(bankCode = bank?.code).takeIf {
                notificationListenerEnabled && bankAppNotificationEnabled && bank != null
            }
        }

        CaptureChannel.WECHAT_NOTIFICATION -> signal.copy(bankCode = null).takeIf {
            notificationListenerEnabled && wechatNotificationEnabled
        }

        CaptureChannel.ALIPAY_NOTIFICATION -> signal.copy(bankCode = null).takeIf {
            notificationListenerEnabled && alipayNotificationEnabled
        }
    }
}
