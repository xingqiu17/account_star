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
            val epoch = ledger.epoch()
            ledger.reconcile(epoch, now)
            val decision = ledger.local {
                val matched = exact(epoch, entry, now)
                val rows = if (matched) emptyList() else candidates(epoch, entry)
                CaptureDedupPolicy.decide(entry, matched, rows.map { it.candidate })
            }
            if (currentConfig().allowed(signal) == null) {
                AutoCaptureOutcome.Ignored
            } else {
                withContext(NonCancellable) { ledger.applyDecision(epoch, decision, entry, now) }
            }
        }

    override suspend fun resolveEditableTransaction(
        captureEventId: String,
        editToken: String
    ): Long? = serialized({ null }) {
        if (captureEventId.isBlank() || editToken.isBlank()) return@serialized null
        val ledger = open() ?: return@serialized null
        val now = calendar.nowMillis()
        val epoch = ledger.epoch()
        ledger.reconcile(epoch, now)
        val record = ledger.local { find(epoch, captureEventId) } ?: return@serialized null
        if (record.editToken != editToken) return@serialized null
        record.transactionId.takeIf { ledger.exists(it) }
    }

    override suspend fun undoCaptured(captureEventId: String): UndoCaptureResult =
        serialized(UndoCaptureResult::Failed) {
            val ledger =
                open() ?: return@serialized UndoCaptureResult.Failed(AppError.LEDGER_UNAVAILABLE)
            val now = calendar.nowMillis()
            val epoch = ledger.epoch()
            ledger.reconcile(epoch, now)
            val record = ledger.local { find(epoch, captureEventId) }
                ?: return@serialized UndoCaptureResult.AlreadyRemoved
            withContext(NonCancellable) {
                ledger.local { save(record.copy(state = CaptureState.PENDING_UNDO)) }
                val result = ledger.remove(record)
                when (result) {
                    UndoCaptureResult.Undone -> {
                        ledger.local { undo(record, now) }
                        ledger.syncCopy()
                    }

                    UndoCaptureResult.AlreadyRemoved -> ledger.local { undo(record, now) }

                    UndoCaptureResult.AlreadyEdited -> {
                        ledger.local { save(record.copy(state = CaptureState.COMMITTED)) }
                    }

                    is UndoCaptureResult.Failed -> {
                        ledger.local { save(record.copy(state = CaptureState.COMMITTED)) }
                    }
                }
                result
            }
        }

    private suspend fun CaptureLedger.reconcile(epoch: String, now: Long) {
        val pending = local {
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
                        local { save(committed) }
                    } else {
                        local { discard(record) }
                    }
                }

                CaptureState.PENDING_UNDO -> {
                    if (exists(record.transactionId)) {
                        local { save(record.copy(state = CaptureState.COMMITTED)) }
                    } else {
                        local { undo(record, now) }
                    }
                }

                CaptureState.COMMITTED, CaptureState.UNDONE -> Unit
            }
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
        val pending = entry.pendingRecord(epoch, now)
        local { save(pending, entry) }
        var committed: CaptureRecord? = null
        try {
            committed = insert(pending, entry)
        } finally {
            if (committed == null) runCatching { local { discard(pending) } }
        }
        val result = requireNotNull(committed)
        local { save(result) }
        syncCopy()
        return result.saved(false)
    }

    private suspend fun CaptureLedger.merge(
        epoch: String,
        event: String,
        entry: ParsedCapture,
        now: Long?
    ): AutoCaptureOutcome {
        val original = local { find(epoch, event) } ?: return AutoCaptureOutcome.Ignored
        val updated = now?.let { upgrade(original, entry, it) }
        val base = updated ?: original
        val channels = base.candidate.mergedChannels + entry.channel
        val keys = base.candidate.eventKeys + setOfNotNull(entry.stableEventKey)
        val merged = base.copy(
            candidate = base.candidate.copy(mergedChannels = channels, eventKeys = keys)
        )
        local { save(merged, entry) }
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
    val sender = signal.sourceKey
    val code = BankCatalog.matchSms(sender, signal.body)?.code
    val custom = sender in customSmsSenders && BankCatalog.isValidCustomSender(sender)
    return signal.copy(bankCode = code).takeIf { custom || code in selectedBankCodes }
}

private fun AutoCaptureConfig.allowed(signal: RawCaptureSignal): RawCaptureSignal? {
    if (!masterEnabled) return null
    return when (signal.channel) {
        CaptureChannel.WECHAT_ACCESSIBILITY -> signal.copy(bankCode = null).takeIf {
            accessibilityEnabled && wechatAccessibilityEnabled
        }

        CaptureChannel.ALIPAY_ACCESSIBILITY -> signal.copy(bankCode = null).takeIf {
            accessibilityEnabled && alipayAccessibilityEnabled
        }

        CaptureChannel.BANK_SMS -> allowedSms(signal)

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
