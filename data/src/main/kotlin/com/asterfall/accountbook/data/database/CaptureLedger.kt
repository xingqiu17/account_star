package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.AutoCaptureConfig
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.RawCaptureSignal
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
    val fingerprint: CaptureFingerprint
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

    fun committed() =
        copy(state = CaptureState.COMMITTED, pendingUpgrade = null, pendingClaim = null)

    fun upgraded(): CaptureRecord {
        val target = requireNotNull(pendingUpgrade)
        val merged = candidate.merged(
            target.channel,
            target.bankCode,
            target.senderKey,
            target.eventKey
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

internal fun DedupCandidate.merged(
    source: CaptureChannel,
    bank: String?,
    sender: String?,
    key: String?
) = copy(
    bankCode = bankCode ?: bank,
    senderKey = senderKey ?: sender,
    mergedChannels = mergedChannels + source,
    eventKeys = eventKeys + setOfNotNull(key)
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
        setOfNotNull(stableEventKey), senderKey = senderKey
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
        entry.bankCode, entry.senderKey, entry.stableEventKey, entry.fingerprint()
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
    val preciseInbox: Boolean = false
) {
    fun duplicate(progress: CaptureProgress, epoch: String): Boolean {
        val active = (at - CaptureCatchUpPolicy.SEEN_RETENTION_MILLIS)..Long.MAX_VALUE
        if (hash != null && progress.seen(epoch, hash, active)) return true
        return claim != null && progress.pair(epoch, this)
    }
}

internal fun RawCaptureSignal.consumption(now: Long): Consumption {
    val event = stableEventKey?.takeIf(::isSignalHash)
    val preciseInbox = channel == CaptureChannel.BANK_SMS && catchUp != null && !fallbackSmsDate
    val claim = if (channel == CaptureChannel.BANK_SMS && !preciseInbox) {
        val source = if (catchUp == null) SmsSource.BROADCAST else SmsSource.INBOX
        val time = receivedAtMillis ?: timestampMillis
        SmsClaim(CaptureCatchUpPolicy.smsBodySeenHash(sourceKey, body), time, source, event)
    } else {
        null
    }
    return Consumption(event, claim, now, preciseInbox)
}

internal class EpochChanged : RuntimeException()

internal fun checkEpoch(current: String, expected: String) {
    if (current != expected) throw EpochChanged()
}

internal interface CaptureLedger {
    suspend fun epoch(): String
    suspend fun <T> local(expectedEpoch: String, action: CaptureHistory.() -> T): T
    suspend fun findExisting(record: CaptureRecord): TransactionEntity?
    suspend fun findTransaction(transactionId: Long): TransactionEntity?
    suspend fun insert(epoch: String, entry: ParsedCapture, consumed: Consumption): CaptureRecord
    suspend fun upgrade(
        record: CaptureRecord,
        entry: ParsedCapture,
        consumed: Consumption
    ): CaptureRecord?
    suspend fun remove(record: CaptureRecord): UndoCaptureResult
    suspend fun syncCopy()
}

internal class RoomCaptureLedger(
    private val manager: LedgerSessionManager,
    private val session: LedgerSession,
    private val sync: suspend (LedgerHandle, Long) -> Unit
) : CaptureLedger {
    private val transactions get() = session.database.transactions()

    private fun currentEpoch() = session.connection.versionInfo().let { "${it.id}|${it.recovery}" }

    override suspend fun epoch() = manager.exclusive(session) { currentEpoch() }

    // 追加导入也会推进同一会话的恢复键，必须在门锁内核对后才能清理或补写快照。
    override suspend fun <T> local(expectedEpoch: String, action: CaptureHistory.() -> T) =
        manager.exclusive(session) {
            checkEpoch(currentEpoch(), expectedEpoch)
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
        manager.write(session) {
            checkEpoch(currentEpoch(), epoch)
            val target = resolve(entry)
            val pending = entry.pendingRecord(epoch, consumed.at, target.name, target.categoryId)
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
    ) = manager.write(session) { db ->
        checkEpoch(currentEpoch(), record.epoch)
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

    override suspend fun remove(record: CaptureRecord) = manager.write(session) {
        checkEpoch(currentEpoch(), record.epoch)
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

    override suspend fun syncCopy() {
        val revision = manager.exclusive(session) { session.connection.versionInfo().revision }
        sync(RoomHandle(session), revision)
    }
}
