package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.data.backup.undefined
import com.asterfall.accountbook.data.backup.versionInfo
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.UndoCaptureResult
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.rule.SystemCategories
import java.util.UUID

internal enum class CaptureState { PENDING_INSERT, COMMITTED, PENDING_UNDO, UNDONE }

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
    val state: CaptureState = CaptureState.COMMITTED
) {
    val eventId get() = candidate.captureEventId

    fun matches(row: TransactionEntity) = row.id == transactionId &&
        row.updatedAt == savedUpdatedAt && row.amountFen == candidate.amountFen &&
        row.name == savedName && row.categoryId == savedCategoryId
}

internal fun ParsedCapture.pendingRecord(epoch: String, createdAt: Long) = CaptureRecord(
    DedupCandidate(
        UUID.randomUUID().toString(), timestampMillis, type, amountFen, channel, bankCode,
        normalizedName, hasMerchantName, isThirdPartyProxy, proxyTarget, setOf(channel)
    ),
    epoch,
    0L,
    name,
    0L,
    createdAt,
    transactionDate.toString(),
    createdAt,
    UUID.randomUUID().toString(),
    CaptureState.PENDING_INSERT
)

internal interface CaptureLedger {
    suspend fun epoch(): String
    suspend fun <T> local(action: CaptureHistory.() -> T): T
    suspend fun findExisting(record: CaptureRecord): TransactionEntity?
    suspend fun exists(transactionId: Long): Boolean
    suspend fun insert(record: CaptureRecord, entry: ParsedCapture): CaptureRecord
    suspend fun upgrade(record: CaptureRecord, entry: ParsedCapture, now: Long): CaptureRecord?
    suspend fun remove(record: CaptureRecord): UndoCaptureResult
    suspend fun syncCopy()
}

internal class RoomCaptureLedger(
    private val manager: LedgerSessionManager,
    private val session: LedgerSession,
    private val sync: suspend (LedgerHandle, Long) -> Unit
) : CaptureLedger {
    private val transactions get() = session.database.transactions()

    override suspend fun epoch() = manager.exclusive(session) {
        val version = session.connection.versionInfo()
        "${version.id}|${version.recovery}"
    }

    // 换库与本机快照写入共用会话门锁，禁止旧会话在换库清理后补写。
    override suspend fun <T> local(action: CaptureHistory.() -> T) = manager.exclusive(session) {
        manager.captureStore.action()
    }

    override suspend fun findExisting(record: CaptureRecord): TransactionEntity? =
        manager.exclusive(session) {
            val sql = """SELECT t.id,t.category_id,t.name,t.normalized_name,t.amount_fen,
                t.transaction_date,t.created_at,t.updated_at FROM transactions t
                JOIN categories c ON c.id=t.category_id
                WHERE c.type=? AND c.icon_key=? AND t.created_at=? AND t.amount_fen=?
                AND t.transaction_date=? AND t.normalized_name=? LIMIT 1"""
            val args = arrayOf<Any>(
                record.candidate.type.name,
                SystemCategories.UNDEFINED_ICON_KEY,
                record.createdAt,
                record.candidate.amountFen,
                record.date,
                record.candidate.normalizedName
            )
            session.connection.query(sql, args).use { cursor ->
                if (!cursor.moveToFirst()) return@exclusive null
                var col = 0
                TransactionEntity(
                    cursor.getLong(col++),
                    cursor.getLong(col++),
                    cursor.getString(col++),
                    cursor.getString(col++),
                    cursor.getLong(col++),
                    cursor.getString(col++),
                    cursor.getLong(col++),
                    cursor.getLong(col)
                )
            }
        }

    override suspend fun exists(transactionId: Long) = manager.exclusive(session) {
        transactions.find(transactionId) != null
    }

    override suspend fun insert(record: CaptureRecord, entry: ParsedCapture) =
        manager.write(session) {
            val category = session.database.categories()
                .matching(entry.type, SystemCategories.UNDEFINED_NORMALIZED)?.id
                ?: session.undefined(entry.type)
            val row = TransactionEntity(
                0,
                category,
                entry.name,
                entry.normalizedName,
                entry.amountFen,
                entry.transactionDate.toString(),
                record.createdAt,
                record.createdAt
            )
            val key = session.transactionIds.insert(session) {
                transactions.insert(row.copy(id = it))
            }
            session.advance()
            record.copy(
                transactionId = key,
                savedCategoryId = category,
                savedUpdatedAt = record.createdAt,
                state = CaptureState.COMMITTED
            )
        }

    override suspend fun upgrade(record: CaptureRecord, entry: ParsedCapture, now: Long) =
        manager.write(session) { db ->
            val row = transactions.find(record.transactionId)?.entry ?: return@write null
            if (!record.matches(row)) return@write null
            val updated = maxOf(now, row.updatedAt + 1)
            val sql = "UPDATE transactions SET name=?,normalized_name=?,updated_at=? WHERE id=?"
            db.compileStatement(sql).use {
                var slot = 1
                it.bindString(slot++, entry.name)
                it.bindString(slot++, entry.normalizedName)
                it.bindLong(slot++, updated)
                it.bindLong(slot, row.id)
                session.advance(it.executeUpdateDelete())
            }
            record.copy(
                candidate = record.candidate.copy(
                    normalizedName = entry.normalizedName,
                    hasMerchantName = true,
                    isThirdPartyProxy = false,
                    mergedChannels = record.candidate.mergedChannels + entry.channel
                ),
                savedName = entry.name,
                savedUpdatedAt = updated,
                state = CaptureState.COMMITTED
            )
        }

    override suspend fun remove(record: CaptureRecord) = manager.write(session) {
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
