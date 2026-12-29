package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.AutoCaptureOutcome
import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
import com.asterfall.accountbook.domain.rule.NameRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.util.UUID

internal enum class CaptureState {
    PENDING_INSERT,
    PENDING_UPGRADE,
    COMMITTED,
    PENDING_UNDO,
    UNDONE
}

internal data class CaptureFingerprint(val value: String, val at: Long)

internal fun ParsedCapture.fingerprint() = CaptureFingerprint(exactFingerprint, timestampMillis)

internal data class PendingUpgrade(
    val name: String,
    val categoryId: Long,
    val updatedAt: Long,
    val normalizedSource: String,
    val channel: CaptureChannel,
    val bankCode: String?,
    val senderKey: String?,
    val eventKey: String?,
    val fingerprint: CaptureFingerprint,
    val tradeRefs: Set<TradeRefDigest> = emptySet()
)

internal data class CaptureRecord(
    val candidate: DedupCandidate,
    val epoch: String,
    val transactionId: Long,
    val savedName: String,
    val savedCategoryId: Long,
    val savedUpdatedAt: Long,
    val date: String,
    val createdAt: Long,
    val editToken: String,
    val state: CaptureState = CaptureState.COMMITTED,
    val pendingUpgrade: PendingUpgrade? = null,
    val pendingClaim: SmsClaim? = null
) {
    val eventId get() = candidate.captureEventId

    fun matches(row: TransactionEntity) = row.id == transactionId &&
        row.createdAt == createdAt && row.transactionDate == date &&
        row.updatedAt == savedUpdatedAt && row.amountFen == candidate.amountFen &&
        row.name == savedName && row.categoryId == savedCategoryId

    fun preferredOver(other: CaptureRecord) = when {
        state == CaptureState.UNDONE -> true
        other.state == CaptureState.UNDONE -> false
        else -> candidate.hasMerchantName
    }

    fun merged(entry: ParsedCapture, absorbed: CaptureRecord? = null): CaptureRecord {
        val combined = candidate.merged(
            entry.channel,
            entry.bankCode,
            entry.senderKey,
            entry.stableEventKey,
            entry.tradeRefs
        ).copy(isRefund = candidate.isRefund || entry.isRefund)
        return copy(candidate = absorbed?.let { combined.absorb(it.candidate) } ?: combined)
    }

    fun recovered(now: Long) = Consumption(
        candidate.eventKeys.firstOrNull(::isSignalHash),
        pendingClaim,
        now,
        billProvider = candidate.channel.billProvider
    )

    fun saved(upgraded: Boolean) = AutoCaptureOutcome.Saved(
        eventId,
        transactionId,
        candidate.type,
        candidate.amountFen,
        savedName,
        upgraded,
        editToken
    )

    fun committed() =
        copy(state = CaptureState.COMMITTED, pendingUpgrade = null, pendingClaim = null)

    fun upgraded(): CaptureRecord {
        val target = requireNotNull(pendingUpgrade)
        val merged = candidate.merged(
            target.channel,
            target.bankCode,
            target.senderKey,
            target.eventKey,
            target.tradeRefs
        )
        return committed().copy(
            candidate = merged.copy(
                normalizedName = target.normalizedSource,
                hasMerchantName = true,
                isThirdPartyProxy = false
            ),
            savedName = target.name,
            savedCategoryId = target.categoryId,
            savedUpdatedAt = target.updatedAt
        )
    }
}

private fun DedupCandidate.merged(
    source: CaptureChannel,
    bank: String?,
    sender: String?,
    key: String?,
    references: Set<TradeRefDigest>
) = copy(
    tradeRefs = tradeRefs + references,
    bankCode = bankCode ?: bank,
    senderKey = senderKey ?: sender,
    mergedChannels = mergedChannels + source,
    eventKeys = eventKeys + setOfNotNull(key)
)

private fun DedupCandidate.absorb(other: DedupCandidate) = copy(
    tradeRefs = tradeRefs + other.tradeRefs,
    bankCode = bankCode ?: other.bankCode,
    senderKey = senderKey ?: other.senderKey,
    mergedChannels = mergedChannels + other.mergedChannels,
    eventKeys = eventKeys + other.eventKeys
)

internal fun ParsedCapture.pendingRecord(
    epoch: String,
    createdAt: Long,
    savedName: String,
    categoryId: Long
) = CaptureRecord(
    DedupCandidate(
        UUID.randomUUID().toString(), timestampMillis, type, amountFen, channel, bankCode,
        normalizedName, hasMerchantName, isThirdPartyProxy, proxyTarget, setOf(channel),
        setOfNotNull(stableEventKey, refundSmsKey), senderKey = senderKey, tradeRefs = tradeRefs,
        isRefund = isRefund
    ),
    epoch,
    0L,
    savedName,
    categoryId,
    createdAt,
    transactionDate.toString(),
    createdAt,
    UUID.randomUUID().toString(),
    CaptureState.PENDING_INSERT
)

internal fun CaptureRecord.prepareUpgrade(
    entry: ParsedCapture,
    now: Long,
    name: String,
    categoryId: Long
) = copy(
    state = CaptureState.PENDING_UPGRADE,
    pendingUpgrade = PendingUpgrade(
        name, categoryId, maxOf(now, savedUpdatedAt + 1), entry.normalizedName, entry.channel,
        entry.bankCode, entry.senderKey, entry.stableEventKey, entry.fingerprint(), entry.tradeRefs
    )
)

internal fun CaptureRecord.transaction() = TransactionEntity(
    transactionId,
    savedCategoryId,
    savedName,
    NameRules.normalize(savedName),
    candidate.amountFen,
    date,
    createdAt,
    savedUpdatedAt
)

internal fun CaptureProgress.configure(
    epoch: String,
    config: AutoCaptureConfig,
    now: Long
): CaptureCatchUpCursor {
    val previous = cursor(epoch)
    val initial = previous ?: CaptureCatchUpCursor(epoch)
    val next = initial.configured(config, now, replacedAt(epoch))
    if (previous != next) write(next)
    return next
}

private val signalPattern = Regex("[a-f0-9]{64}")

internal fun isSignalHash(value: String) = signalPattern.matches(value)

internal enum class SmsSource { BROADCAST, INBOX }

internal data class SmsClaim(
    val hash: String,
    val time: Long,
    val source: SmsSource,
    val signalHash: String? = null
) {
    val window get() = if (source == SmsSource.INBOX) {
        CaptureCatchUpPolicy.bodyWindow(time)
    } else {
        CaptureCatchUpPolicy.inboxWindow(time)
    }
}

internal data class Consumption(
    val hash: String?,
    val claim: SmsClaim?,
    val at: Long,
    val preciseInbox: Boolean = false,
    val billProvider: BillSyncProvider? = null
) {
    fun duplicate(progress: CaptureProgress, epoch: String): Boolean {
        val active = (at - CaptureCatchUpPolicy.SEEN_RETENTION_MILLIS)..Long.MAX_VALUE
        if (hash != null && progress.seen(epoch, hash, active)) return true
        return claim != null && progress.pair(epoch, this)
    }
}

internal fun RawCaptureSignal.consumption(now: Long): Consumption {
    val event = stableEventKey?.takeIf(::isSignalHash)
    val directSms = channel.transport == CaptureSourceTransport.DIRECT_SMS
    val preciseInbox = directSms && catchUp != null && !fallbackSmsDate
    val claim = if (directSms && !preciseInbox) {
        val source = if (catchUp == null) SmsSource.BROADCAST else SmsSource.INBOX
        val time = receivedAtMillis ?: timestampMillis
        SmsClaim(CaptureCatchUpPolicy.smsBodySeenHash(sourceKey, body), time, source, event)
    } else {
        null
    }
    return Consumption(event, claim, now, preciseInbox, channel.billProvider)
}

// 由账本写锁串行分配。进程重开时从快照恢复上界，避免同毫秒同额交易误认前一行。
internal class CaptureCreationClock(private val initial: () -> Long) {
    private var lastCreatedAt: Long? = null

    fun next(now: Long): Long = maxOf(now, (lastCreatedAt ?: initial()) + 1).also {
        lastCreatedAt = it
    }
}

internal class EpochChanged : RuntimeException()

internal fun checkEpoch(current: String, expected: String) {
    if (current != expected) throw EpochChanged()
}

internal interface CaptureLedger {
    suspend fun epoch(): String
    suspend fun <T> withBillLock(epoch: String, action: suspend CaptureLedger.() -> T): T
    suspend fun <T> local(expectedEpoch: String, action: suspend CaptureHistory.() -> T): T
    suspend fun findExisting(record: CaptureRecord): TransactionEntity?
    suspend fun findTransaction(transactionId: Long): TransactionEntity?
    suspend fun insert(epoch: String, entry: ParsedCapture, consumed: Consumption): CaptureRecord
    suspend fun upgrade(
        record: CaptureRecord,
        entry: ParsedCapture,
        consumed: Consumption
    ): CaptureRecord?
    suspend fun remove(record: CaptureRecord): UndoCaptureResult
    suspend fun syncCopy(billEpoch: String? = null)

    suspend fun saveConsolidation(
        survivor: CaptureRecord,
        absorbed: CaptureRecord?,
        entry: ParsedCapture,
        consumed: Consumption
    ): CaptureRecord? {
        val combined = survivor.merged(entry, absorbed)
        val needsMerchant = survivor.state == CaptureState.COMMITTED && entry.hasMerchantName &&
            !survivor.candidate.hasMerchantName && absorbed?.candidate?.hasMerchantName == false
        if (!needsMerchant) {
            local(survivor.epoch) { save(combined, entry.fingerprint(), consumed, absorbed) }
            return null
        }
        // 先归并旧凭据，再走可恢复的两阶段映射；升级完成前不消费补全帧指纹。
        local(survivor.epoch) { save(combined, absorbed = absorbed) }
        val updated = upgrade(combined, entry, consumed)
        local(survivor.epoch) { save(updated ?: combined, entry.fingerprint(), consumed) }
        return updated
    }
}

internal class RoomCaptureLedger(
    private val manager: LedgerSessionManager,
    private val session: LedgerSession,
    private val sync: suspend (LedgerHandle, Long) -> Unit,
    private val billOwner: Any? = null
) : CaptureLedger {
    private val transactions get() = session.database.transactions()

    private val currentEpoch get() = session.connection.versionInfo().let {
        "${it.id}|${it.recovery}"
    }

    override suspend fun epoch() = manager.exclusive(session, billOwner) { currentEpoch }

    // 仅 withBillLock 内的批量写入延后通知；实时写入与撤销仍逐次通知。
    private val notifyChanged get() = billOwner == null

    override suspend fun <T> withBillLock(epoch: String, action: suspend CaptureLedger.() -> T): T {
        val token = Any()
        return manager.exclusive(session, token) {
            checkEpoch(currentEpoch, epoch)
            RoomCaptureLedger(manager, session, sync, token).action()
        }
    }

    // 追加导入也会推进同一会话的恢复键，必须在门锁内核对后才能清理或补写快照。
    override suspend fun <T> local(expectedEpoch: String, action: suspend CaptureHistory.() -> T) =
        manager.exclusive(session, billOwner) {
            checkEpoch(currentEpoch, expectedEpoch)
            manager.captureStore.action()
        }

    override suspend fun findExisting(record: CaptureRecord): TransactionEntity? =
        manager.exclusive(session) {
            // 仅 v4 及以前的待插入快照没有类别 ID，当时只可能写入未定义类别。
            val category = if (record.savedCategoryId == 0L) {
                session.database.categories()
                    .matching(record.candidate.type, SystemCategories.UNDEFINED_NORMALIZED)?.id
                    ?: return@exclusive null
            } else {
                record.savedCategoryId
            }
            val sql = """SELECT t.id FROM transactions t JOIN categories c ON c.id=t.category_id
                WHERE c.type=? AND t.category_id=? AND t.created_at=? AND t.updated_at=?
                AND t.amount_fen=? AND t.transaction_date=? AND t.name=? LIMIT 1"""
            val args = arrayOf<Any>(
                record.candidate.type.name,
                category,
                record.createdAt,
                record.createdAt,
                record.candidate.amountFen,
                record.date,
                record.savedName
            )
            session.connection.query(sql, args).use { cursor ->
                if (!cursor.moveToFirst()) return@exclusive null
                transactions.find(cursor.getLong(0))?.entry
            }
        }

    override suspend fun findTransaction(transactionId: Long) = manager.exclusive(session) {
        transactions.find(transactionId)?.entry
    }

    private fun resolve(entry: ParsedCapture) = with(session.database) {
        val mapping = if (entry.hasMerchantName) {
            mappingDao().find(entry.type, entry.normalizedName)?.toDomain()
        } else {
            null
        }
        val category = mapping?.targetCategoryId?.let { categories().find(it)?.model() }
        val undefined = categories().matching(entry.type, SystemCategories.UNDEFINED_NORMALIZED)?.id
            ?: session.insertUndefined(entry.type)
        CaptureMappingRules.resolve(entry, mapping, category, undefined)
    }

    // 解析、固化本机快照和写主库共用写锁；主库回滚或提交后中断均留待核对。
    override suspend fun insert(epoch: String, entry: ParsedCapture, consumed: Consumption) =
        manager.write(session, notifyChanged, billOwner) {
            checkEpoch(currentEpoch, epoch)
            val target = resolve(entry)
            val createdAt = manager.captureStore.creationClock.next(consumed.at)
            val pending = entry.pendingRecord(epoch, createdAt, target.name, target.categoryId)
                .copy(pendingClaim = consumed.claim)
            manager.captureStore.save(pending, entry.fingerprint())
            val row = pending.transaction()
            val key = session.transactionIds.insert(session) {
                transactions.insert(row.copy(id = it))
            }
            session.advance()
            pending.committed().copy(transactionId = key)
        }

    override suspend fun upgrade(
        record: CaptureRecord,
        entry: ParsedCapture,
        consumed: Consumption
    ) = manager.write(session, notifyChanged, billOwner) { db ->
        checkEpoch(currentEpoch, record.epoch)
        val row = transactions.find(record.transactionId)?.entry ?: return@write null
        if (!record.matches(row)) return@write null
        val target = resolve(entry)
        val pending = record.prepareUpgrade(entry, consumed.at, target.name, target.categoryId)
            .copy(pendingClaim = consumed.claim)
        manager.captureStore.save(pending)
        val updated = pending.upgraded()
        val sql = "UPDATE transactions SET name=?,normalized_name=?,category_id=?," +
            "updated_at=? WHERE id=?"
        db.compileStatement(sql).use {
            var slot = 1
            it.bindString(slot++, updated.savedName)
            it.bindString(slot++, NameRules.normalize(updated.savedName))
            it.bindLong(slot++, updated.savedCategoryId)
            it.bindLong(slot++, updated.savedUpdatedAt)
            it.bindLong(slot, row.id)
            session.advance(it.executeUpdateDelete())
        }
        updated
    }

    override suspend fun remove(record: CaptureRecord) =
        manager.write(session, notifyChanged, billOwner) {
            checkEpoch(currentEpoch, record.epoch)
            val row = transactions.find(record.transactionId)?.entry
            when {
                row == null -> UndoCaptureResult.AlreadyRemoved

                !record.matches(row) -> UndoCaptureResult.AlreadyEdited

                else -> {
                    session.advance(transactions.delete(row.id))
                    UndoCaptureResult.Undone
                }
            }
        }

    override suspend fun syncCopy(billEpoch: String?) {
        val revision = manager.exclusive(session) {
            if (billEpoch != null) checkEpoch(currentEpoch, billEpoch)
            val latest = session.connection.versionInfo().revision
            if (billEpoch != null) manager.changed(session.id, latest)
            latest
        }
        sync(session.handle, revision)
    }
}
