package com.asterfall.accountbook.data.database

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.asterfall.accountbook.data.database.CaptureStoreV6.markHash
import com.asterfall.accountbook.domain.model.CaptureCatchUpCursor
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.CaptureSourceTransport
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TradeRefDigest
import com.asterfall.accountbook.domain.model.TradeRefKind
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.CaptureCatchUpPolicy
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

private val retentionMillis = TimeUnit.DAYS.toMillis(7)
private val billRetentionMillis = TimeUnit.DAYS.toMillis(45)
private val maxWindow = CaptureDedupPolicy.windowMillis(
    CaptureChannel.WECHAT_BILL_SYNC,
    CaptureChannel.ALIPAY_BILL_SYNC
)

internal fun captureCutoff(now: Long) = now - retentionMillis

internal fun captureWindow(at: Long, radius: Long = maxWindow) = (at - radius)..(at + radius)

internal fun fingerprintActive(
    stored: Long,
    at: Long,
    undoneEventAt: Long? = null,
    sameEvent: Boolean = false,
    channel: CaptureChannel = CaptureChannel.WECHAT_NOTIFICATION
): Boolean {
    val radius = CaptureDedupPolicy.windowMillis(channel, channel)
    val window = captureWindow(at, radius)
    if (stored !in window) return false
    // 跨源补全可能恰在第 60 秒。超出原窗口只认同一事件键且投递本身在原窗口内的刷新。
    return undoneEventAt == null || undoneEventAt in window ||
        (sameEvent && stored in captureWindow(undoneEventAt, radius))
}

internal interface CaptureProgress {
    fun cursor(epoch: String): CaptureCatchUpCursor?
    fun write(cursor: CaptureCatchUpCursor)
    fun seen(epoch: String, hash: String, window: LongRange): Boolean
    fun replacedAt(epoch: String): Long
    fun pair(epoch: String, consumption: Consumption): Boolean
    fun mark(epoch: String, consumed: Consumption)
    fun settle(epoch: String, hashes: Set<String>)
    fun touch(epoch: String, hashes: Set<String>, now: Long)
}

internal interface CaptureHistory {
    val bills: BillSyncStorage
    val progress: CaptureProgress
    fun prune(epoch: String, now: Long)
    fun pending(epoch: String): List<CaptureRecord>
    fun fingerprintEvent(epoch: String, entry: ParsedCapture): String?
    fun candidates(
        epoch: String,
        entry: ParsedCapture,
        state: CaptureState = CaptureState.COMMITTED
    ): List<CaptureRecord>
    fun find(
        epoch: String,
        event: String,
        state: CaptureState = CaptureState.COMMITTED
    ): CaptureRecord?
    fun save(
        record: CaptureRecord,
        fingerprint: CaptureFingerprint? = null,
        consumed: Consumption? = null,
        absorbed: CaptureRecord? = null
    )
    fun discard(record: CaptureRecord)
    fun undo(record: CaptureRecord, now: Long)
}

private const val V6 = 6
private const val V7 = 7
private const val STORE_VERSION = 8
private const val SENDER_VERSION = 5
private val v6SinceColumns = mapOf(
    CaptureChannel.BANK_SMS to "sms_since",
    CaptureChannel.WECHAT_NOTIFICATION to "wechat_since",
    CaptureChannel.ALIPAY_NOTIFICATION to "alipay_since",
    CaptureChannel.BANK_APP_NOTIFICATION to "bank_app_since",
    CaptureChannel.BANK_SMS_NOTIFICATION to "bank_sms_notif_since"
)

private const val A11Y_SINCE = "alipay_a11y_v2_since"
private val sinceColumns = v6SinceColumns + mapOf(
    CaptureChannel.ALIPAY_ACCESSIBILITY_V2 to A11Y_SINCE,
    CaptureChannel.WECHAT_ACCESSIBILITY_PAGE to CaptureStoreV8.WECHAT_SINCE
)

internal object CaptureStoreV7 {
    fun migrateFromV6(execute: (String) -> Unit) {
        for (prefix in listOf("", "upgrade_")) {
            execute("ALTER TABLE capture_records ADD COLUMN ${prefix}trade_ref_hash TEXT")
            execute("ALTER TABLE capture_records ADD COLUMN ${prefix}trade_ref_kind TEXT")
        }
        execute("ALTER TABLE capture_records ADD COLUMN is_refund INTEGER NOT NULL DEFAULT 0")
        // v6 撤销曾将指纹改为撤销时间，恢复原交易窗口，不改已提交记录的各通道投递时间。
        execute(
            """UPDATE capture_fingerprints SET captured_at=(SELECT r.captured_at
                FROM capture_records r WHERE r.event_id=capture_fingerprints.event_id)
                WHERE event_id IN (SELECT event_id FROM capture_records
                WHERE state='UNDONE' AND captured_at IS NOT NULL)"""
        )
        execute("ALTER TABLE capture_watermark ADD COLUMN $A11Y_SINCE INTEGER NOT NULL DEFAULT 0")
    }
}

internal object CaptureStoreV6 {
    fun SQLiteDatabase.markHash(epoch: String, hash: String, kind: String, now: Long) {
        val fields = arrayOf<Any>(hash, epoch, now, kind)
        execSQL("INSERT OR REPLACE INTO capture_seen VALUES(?,?,?,?)", fields)
    }

    private val tables = listOf(
        "capture_records",
        "capture_seen",
        "capture_watermark",
        "capture_sms_claims",
        "bill_sync_state",
        "bill_sync_tombstones"
    )

    const val SETTLE = """UPDATE capture_sms_claims SET paired=1 WHERE ledger_epoch=?
        AND source='BROADCAST' AND signal_hash=? AND paired=0"""

    const val PAIR = """UPDATE capture_sms_claims SET paired=1 WHERE claim_id=(
        SELECT claim_id FROM capture_sms_claims WHERE ledger_epoch=? AND body_hash=?
        AND source<>? AND paired=0 AND event_time BETWEEN ? AND ?
        ORDER BY event_time, rowid LIMIT 1)"""

    fun clear(execute: (String) -> Unit) {
        execute("DELETE FROM capture_fingerprints")
        for (table in tables) execute("DELETE FROM $table")
        execute("UPDATE capture_meta SET pending_clear=0 WHERE id=1")
    }

    fun advance(execute: (String) -> Unit) {
        for (table in tables) execute("UPDATE $table SET ledger_epoch=? WHERE ledger_epoch=?")
    }

    fun prune(epoch: String, now: Long, delete: (String, String, Array<String>) -> Unit) {
        val stale = "ledger_epoch<>? OR (SELECT pending_clear FROM capture_meta WHERE id=1)=1"
        val expired = """$stale OR (state IN ('COMMITTED','UNDONE') AND captured_at<? AND
            CASE WHEN channel IN ('WECHAT_BILL_SYNC','ALIPAY_BILL_SYNC')
                OR instr(',' || merged_channels || ',', ',WECHAT_BILL_SYNC,')>0
                OR instr(',' || merged_channels || ',', ',ALIPAY_BILL_SYNC,')>0
            THEN max(captured_at,created_at)<CAST(? AS INTEGER) ELSE 1 END)"""
        val cutoffs = arrayOf(
            epoch,
            captureCutoff(now).toString(),
            (now - billRetentionMillis).toString()
        )
        delete("capture_records", expired, cutoffs)
        delete("capture_fingerprints", ORPHAN, emptyArray())
        delete("capture_watermark", stale, arrayOf(epoch))
        delete("bill_sync_state", stale, arrayOf(epoch))
        delete("bill_sync_tombstones", stale, arrayOf(epoch))
        val args = arrayOf(epoch, (now - CaptureCatchUpPolicy.SEEN_RETENTION_MILLIS).toString())
        delete("capture_seen", "$stale OR seen_at<?", args)
        delete("capture_sms_claims", "$stale OR created_at<?", args)
    }

    fun migrateFromV5(execute: (String) -> Unit) {
        execute(
            """CREATE TABLE capture_seen(signal_hash TEXT PRIMARY KEY,ledger_epoch TEXT NOT NULL,
                seen_at INTEGER NOT NULL,kind TEXT NOT NULL)"""
        )
        execute("ALTER TABLE capture_meta ADD COLUMN replaced_at INTEGER NOT NULL DEFAULT 0")
        execute("ALTER TABLE capture_records ADD COLUMN pending_body_hash TEXT")
        execute("ALTER TABLE capture_records ADD COLUMN pending_sms_source TEXT")
        execute("ALTER TABLE capture_records ADD COLUMN pending_received_at INTEGER")
        execute(
            """CREATE TABLE capture_sms_claims(claim_id TEXT PRIMARY KEY,ledger_epoch TEXT NOT NULL,
                body_hash TEXT NOT NULL,event_time INTEGER NOT NULL,source TEXT NOT NULL,
                paired INTEGER NOT NULL DEFAULT 0,created_at INTEGER NOT NULL,signal_hash TEXT)"""
        )
        val fields = v6SinceColumns.values.joinToString { "$it INTEGER NOT NULL DEFAULT 0" }
        execute(
            """CREATE TABLE capture_watermark(id INTEGER PRIMARY KEY CHECK(id=1),
                ledger_epoch TEXT NOT NULL,config_generation INTEGER NOT NULL,
                last_sms_id INTEGER NOT NULL DEFAULT -1,sms_toggle_gen INTEGER NOT NULL DEFAULT 0,
                $fields)"""
        )
    }
}
private const val RETIRED_CHANNELS_VERSION = 4

internal object CaptureStoreV5 {
    val columns = listOf(
        "sender_key TEXT", "upgrade_name TEXT", "upgrade_category_id INTEGER",
        "upgrade_updated_at INTEGER", "upgrade_normalized_source TEXT", "upgrade_channel TEXT",
        "upgrade_bank_code TEXT", "upgrade_sender_key TEXT", "upgrade_event_key TEXT",
        "upgrade_fingerprint TEXT", "upgrade_captured_at INTEGER"
    )

    fun migrateFromV4(execute: (String) -> Unit) {
        for (column in columns) {
            execute("ALTER TABLE capture_records ADD COLUMN $column")
        }
    }
}

private const val STABLE_KEYS_VERSION = 3
private const val ORPHAN = "event_id NOT IN (SELECT event_id FROM capture_records)"
private const val META = "CREATE TABLE capture_meta(id INTEGER PRIMARY KEY CHECK(id=1)," +
    "pending_clear INTEGER NOT NULL DEFAULT 0)"

internal object CaptureSchema {
    fun create(execute: (String) -> Unit) {
        createV7(execute)
        CaptureStoreV8.migrateFromV7(execute)
    }

    fun upgradeFromV4(oldVersion: Int, execute: (String) -> Unit) {
        if (oldVersion < SENDER_VERSION) CaptureStoreV5.migrateFromV4(execute)
        if (oldVersion < V6) CaptureStoreV6.migrateFromV5(execute)
        if (oldVersion < V7) CaptureStoreV7.migrateFromV6(execute)
        if (oldVersion < STORE_VERSION) CaptureStoreV8.migrateFromV7(execute)
    }

    fun createV7(execute: (String) -> Unit) {
        execute(
            """CREATE TABLE capture_records(
                event_id TEXT PRIMARY KEY,ledger_epoch TEXT NOT NULL,transaction_id INTEGER,channel TEXT,
                bank_code TEXT,type TEXT,amount_fen INTEGER,transaction_date TEXT,saved_name TEXT,
                normalized_name TEXT,saved_category_id INTEGER,saved_updated_at INTEGER,
                has_merchant_name INTEGER,is_third_party_proxy INTEGER,proxy_target TEXT,
                merged_channels TEXT NOT NULL DEFAULT '',stable_event_keys TEXT NOT NULL DEFAULT '',
                captured_at INTEGER,edit_token TEXT NOT NULL,
                state TEXT NOT NULL,created_at INTEGER NOT NULL,
                ${CaptureStoreV5.columns.joinToString()})"""
        )
        execute(
            """CREATE TABLE capture_fingerprints(fingerprint TEXT NOT NULL,event_id TEXT NOT NULL,
                captured_at INTEGER NOT NULL,PRIMARY KEY(fingerprint,event_id))"""
        )
        execute("CREATE INDEX capture_time ON capture_records(captured_at)")
        execute(META)
        execute("INSERT INTO capture_meta(id) VALUES(1)")
        CaptureStoreV6.migrateFromV5(execute)
        CaptureStoreV7.migrateFromV6(execute)
    }
}

internal class AutoCaptureStore(context: Context, internal val file: File) :
    SQLiteOpenHelper(context, file.absolutePath, null, STORE_VERSION),
    CaptureHistory {
    override val progress: CaptureProgress = SqlCaptureProgress(this)
    override val bills: BillSyncStorage = SqlBillSyncStorage(this)
    internal val creationClock = CaptureCreationClock {
        readableDatabase.rawQuery("SELECT max(created_at) FROM capture_records", null).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
    }

    internal val transitions = CaptureTransitions(requireNotNull(file.parentFile))

    override fun onCreate(db: SQLiteDatabase) = CaptureSchema.create(db::execSQL)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // 旧快照无法证明所属恢复代，保留空代标识，由首次核对淘汰。
            for (column in listOf("ledger_epoch", "merged_channels", "edit_token", "state")) {
                db.execSQL(
                    "ALTER TABLE capture_records ADD COLUMN $column TEXT NOT NULL DEFAULT ''"
                )
            }
            db.execSQL(
                "ALTER TABLE capture_records ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0"
            )
            db.execSQL(META)
            db.execSQL("INSERT INTO capture_meta(id) VALUES(1)")
        }
        if (oldVersion < STABLE_KEYS_VERSION) {
            db.execSQL(
                "ALTER TABLE capture_records ADD COLUMN stable_event_keys TEXT NOT NULL DEFAULT ''"
            )
        }
        if (oldVersion < RETIRED_CHANNELS_VERSION) {
            val retired = arrayOf("WECHAT_ACCESSIBILITY", "ALIPAY_ACCESSIBILITY")
            for (name in retired) {
                db.execSQL(
                    """UPDATE capture_records SET merged_channels =
                        trim(replace(',' || merged_channels || ',', ?, ','), ',')
                        WHERE instr(merged_channels, ?) > 0""",
                    arrayOf(",$name,", name)
                )
            }
            // 先保留混合记录的事件 ID、撤销快照和全部指纹，再清理纯退役来源。
            val sql = "SELECT event_id, merged_channels FROM capture_records " +
                "WHERE channel IN (?,?) AND merged_channels <> ''"
            val replacements = db.rawQuery(sql, retired).use { rows ->
                buildMap {
                    while (rows.moveToNext()) {
                        val channel = StoredChannels.primary(null, rows.getString(1)) ?: continue
                        put(rows.getString(0), channel.name)
                    }
                }
            }
            for ((event, channel) in replacements) {
                db.execSQL(
                    "UPDATE capture_records SET channel=? WHERE event_id=?",
                    arrayOf(channel, event)
                )
            }
            db.delete("capture_records", "channel IN (?,?)", retired)
            db.delete("capture_fingerprints", ORPHAN, null)
        }
        CaptureSchema.upgradeFromV4(oldVersion, db::execSQL)
    }

    override fun prune(epoch: String, now: Long) = checkedUpdate(epoch) {
        CaptureStoreV6.prune(epoch, now) { table, where, args -> delete(table, where, args) }
        execSQL("UPDATE capture_meta SET pending_clear=0 WHERE id=1 AND pending_clear=1")
    }

    override fun fingerprintEvent(epoch: String, entry: ParsedCapture): String? {
        val sql = """SELECT f.captured_at,r.state,r.event_id,r.captured_at AS event_at,
            r.stable_event_keys
            FROM capture_fingerprints f
            JOIN capture_records r USING(event_id) WHERE r.ledger_epoch=? AND f.fingerprint=?
            AND r.state IN ('COMMITTED','UNDONE')
            AND (r.channel=? OR instr(',' || r.merged_channels || ',', ?) > 0)"""
        val args =
            arrayOf(epoch, entry.exactFingerprint, entry.channel.name, ",${entry.channel.name},")
        return checkedDatabase(epoch).rawQuery(sql, args).use { rows ->
            val eventAt = rows.getColumnIndexOrThrow("event_at")
            val keys = rows.getColumnIndexOrThrow("stable_event_keys")
            while (rows.moveToNext()) {
                val undone = rows.getString(1) == "UNDONE"
                val stored = rows.getLong(0)
                // 无稳定事件键时分钟桶只缩小查询范围，不能证明同额的两次动账是同一笔。
                if (!undone && entry.stableEventKey == null &&
                    stored != entry.timestampMillis
                ) {
                    continue
                }
                val original = if (undone) rows.getLong(eventAt) else null
                val sameEvent = undone && entry.stableEventKey in rows.getString(keys).lines()
                val at = entry.timestampMillis
                if (fingerprintActive(stored, at, original, sameEvent, entry.channel)) {
                    return@use rows.getString(2)
                }
            }
            null
        }
    }

    override fun candidates(
        epoch: String,
        entry: ParsedCapture,
        state: CaptureState
    ): List<CaptureRecord> {
        val window = captureWindow(entry.timestampMillis)
        val args = mutableListOf(
            epoch,
            state.name,
            entry.type.name,
            entry.amountFen.toString(),
            window.first.toString(),
            window.last.toString()
        )
        val pageKey = entry.stableEventKey.takeIf {
            entry.channel.transport == CaptureSourceTransport.ACCESSIBILITY
        }
        val samePage = if (pageKey == null) {
            ""
        } else {
            args += "\n$pageKey\n"
            " OR instr(char(10) || stable_event_keys || char(10), ?) > 0"
        }
        return queryRecords(
            "ledger_epoch=? AND state=? AND type=? AND amount_fen=? " +
                "AND (captured_at BETWEEN ? AND ?$samePage) ORDER BY captured_at DESC",
            args.toTypedArray()
        )
    }

    override fun find(epoch: String, event: String, state: CaptureState) = queryRecords(
        "ledger_epoch=? AND event_id=? AND state=?",
        arrayOf(epoch, event, state.name)
    ).singleOrNull()

    override fun pending(epoch: String) = queryRecords(
        "ledger_epoch=? AND state IN ('PENDING_INSERT','PENDING_UPGRADE','PENDING_UNDO')",
        arrayOf(epoch)
    )

    override fun save(
        record: CaptureRecord,
        fingerprint: CaptureFingerprint?,
        consumed: Consumption?,
        absorbed: CaptureRecord?
    ) = checkedUpdate(record.epoch) {
        if (absorbed != null) {
            val where = "ledger_epoch=? AND event_id=? AND state=?"
            val args = arrayOf(record.epoch, absorbed.eventId, absorbed.state.name)
            check(delete("capture_records", where, args) == 1)
            execSQL(
                "UPDATE OR REPLACE capture_fingerprints SET event_id=? WHERE event_id=?",
                arrayOf(record.eventId, absorbed.eventId)
            )
        }
        if (consumed != null) {
            consumed.hash?.let { markHash(record.epoch, it, "EVENT", consumed.at) }
            consumed.claim?.let { insertClaim(record.epoch, it, consumed.at) }
        }
        if (record.state == CaptureState.PENDING_INSERT && fingerprint != null) {
            insertOrThrow("capture_records", null, record.values())
        } else {
            replaceSnapshot(record)
        }
        record.saveBillKeys(consumed, ::execSQL)
        if (fingerprint != null) {
            val sql = "INSERT OR IGNORE INTO capture_fingerprints VALUES(?,?,?)"
            val args = arrayOf<Any>(fingerprint.value, record.eventId, fingerprint.at)
            execSQL(sql, args)
        }
    }

    override fun discard(record: CaptureRecord) = checkedUpdate(record.epoch) {
        val where = "ledger_epoch=? AND event_id=? AND state='PENDING_INSERT'"
        if (delete("capture_records", where, arrayOf(record.epoch, record.eventId)) == 1) {
            delete("capture_fingerprints", "event_id=?", arrayOf(record.eventId))
        }
    }

    override fun undo(record: CaptureRecord, now: Long) = checkedUpdate(record.epoch) {
        val undone = record.copy(state = CaptureState.UNDONE)
        replaceSnapshot(undone)
        undone.saveBillKeys(null, ::execSQL)
        for (key in record.candidate.eventKeys.filter(::isSignalHash)) {
            markHash(record.epoch, key, "EVENT", now)
        }
        // 撤销只延长原事件键的保护，不改变各通道指纹的原投递时间。
    }
}

private fun SQLiteDatabase.insertClaim(epoch: String, claim: SmsClaim, now: Long) {
    val args = arrayOf<Any?>(
        UUID.randomUUID().toString(),
        epoch,
        claim.hash,
        claim.time,
        claim.source.name,
        now,
        claim.signalHash
    )
    execSQL("INSERT INTO capture_sms_claims VALUES(?,?,?,?,?,0,?,?)", args)
}

internal fun AutoCaptureStore.checkedDatabase(epoch: String): SQLiteDatabase {
    replay(epoch)
    return writableDatabase
}

private class SqlCaptureProgress(private val store: AutoCaptureStore) : CaptureProgress {
    override fun cursor(epoch: String): CaptureCatchUpCursor? {
        val sql = "SELECT * FROM capture_watermark WHERE ledger_epoch=?"
        return store.checkedDatabase(epoch).rawQuery(sql, arrayOf(epoch)).use { row ->
            if (!row.moveToFirst()) return@use null
            fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
            CaptureCatchUpCursor(
                epoch,
                number("config_generation"),
                number("last_sms_id"),
                sinceColumns.mapValues { number(it.value) }.filterValues { it > 0 },
                number("sms_toggle_gen")
            )
        }
    }

    override fun write(cursor: CaptureCatchUpCursor) {
        val values = ContentValues().apply {
            put("id", 1)
            put("ledger_epoch", cursor.epoch)
            put("config_generation", cursor.generation)
            put("last_sms_id", cursor.lastSmsId)
            put("sms_toggle_gen", cursor.smsToggleGen)
            for ((channel, column) in sinceColumns) put(column, cursor.since[channel] ?: 0L)
        }
        store.checkedDatabase(cursor.epoch).replaceOrThrow("capture_watermark", null, values)
    }

    override fun seen(epoch: String, hash: String, window: LongRange): Boolean {
        val sql = "SELECT 1 FROM capture_seen WHERE ledger_epoch=? AND signal_hash=? " +
            "AND seen_at BETWEEN ? AND ?"
        val args = arrayOf(epoch, hash, window.first.toString(), window.last.toString())
        return store.checkedDatabase(epoch).rawQuery(sql, args).use { it.moveToFirst() }
    }

    override fun replacedAt(epoch: String) = store.checkedDatabase(epoch).rawQuery(
        "SELECT replaced_at FROM capture_meta WHERE id=1",
        null
    ).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    override fun pair(epoch: String, consumption: Consumption): Boolean {
        val claim = requireNotNull(consumption.claim)
        var paired = false
        store.checkedUpdate(epoch) {
            paired = compileStatement(CaptureStoreV6.PAIR).use {
                it.bindAllArgsAsStrings(
                    arrayOf(
                        epoch,
                        claim.hash,
                        claim.source.name,
                        claim.window.first.toString(),
                        claim.window.last.toString()
                    )
                )
                it.executeUpdateDelete() == 1
            }
            if (paired) consumption.hash?.let { markHash(epoch, it, "EVENT", consumption.at) }
        }
        return paired
    }

    override fun settle(epoch: String, hashes: Set<String>) = store.checkedUpdate(epoch) {
        compileStatement(CaptureStoreV6.SETTLE).use { statement ->
            statement.bindString(1, epoch)
            for (hash in hashes) {
                statement.bindString(2, hash)
                statement.executeUpdateDelete()
            }
        }
    }

    override fun mark(epoch: String, consumed: Consumption) = store.checkedUpdate(epoch) {
        val event = consumed.hash ?: return@checkedUpdate
        markHash(epoch, event, "EVENT", consumed.at)
        if (consumed.preciseInbox) execSQL(CaptureStoreV6.SETTLE, arrayOf(epoch, event))
    }

    override fun touch(epoch: String, hashes: Set<String>, now: Long) = store.checkedUpdate(epoch) {
        val sql = "UPDATE capture_seen SET seen_at=? WHERE ledger_epoch=? AND signal_hash=?"
        for (hash in hashes) execSQL(sql, arrayOf<Any>(now, epoch, hash))
    }
}

private fun AutoCaptureStore.queryRecords(where: String, args: Array<String>): List<CaptureRecord> =
    checkedDatabase(
        args.first()
    ).rawQuery("SELECT * FROM capture_records WHERE $where", args).use { cursor ->
        buildList { while (cursor.moveToNext()) cursor.record()?.let { add(it) } }
    }

private fun SQLiteDatabase.replaceSnapshot(record: CaptureRecord) {
    val args = arrayOf(record.epoch, record.eventId)
    check(update("capture_records", record.values(), "ledger_epoch=? AND event_id=?", args) == 1)
}

internal fun AutoCaptureStore.update(action: SQLiteDatabase.() -> Unit) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        db.action()
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
}

private fun CaptureRecord.values() = ContentValues().apply {
    put("event_id", eventId)
    put("ledger_epoch", epoch)
    put("edit_token", editToken)
    put("created_at", createdAt)
    put("state", state.name)
    put("merged_channels", candidate.mergedChannels.joinToString(",") { it.name })
    put("stable_event_keys", candidate.eventKeys.joinToString("\n"))
    put("transaction_id", transactionId)
    put("channel", candidate.channel.name)
    put("bank_code", candidate.bankCode)
    put("sender_key", candidate.senderKey)
    put("is_refund", candidate.isRefund)
    put("trade_ref_hash", StoredTradeRefs.encode(candidate.tradeRefs))
    put("trade_ref_kind", candidate.tradeRefs.singleOrNull()?.kind?.name)
    put("upgrade_trade_ref_hash", StoredTradeRefs.encode(pendingUpgrade?.tradeRefs.orEmpty()))
    put("upgrade_trade_ref_kind", pendingUpgrade?.tradeRefs?.singleOrNull()?.kind?.name)
    put("pending_body_hash", pendingClaim?.hash)
    put("pending_sms_source", pendingClaim?.source?.name)
    put("pending_received_at", pendingClaim?.time)
    put("upgrade_name", pendingUpgrade?.name)
    put("upgrade_category_id", pendingUpgrade?.categoryId)
    put("upgrade_updated_at", pendingUpgrade?.updatedAt)
    put("upgrade_normalized_source", pendingUpgrade?.normalizedSource)
    put("upgrade_channel", pendingUpgrade?.channel?.name)
    put("upgrade_bank_code", pendingUpgrade?.bankCode)
    put("upgrade_sender_key", pendingUpgrade?.senderKey)
    put("upgrade_event_key", pendingUpgrade?.eventKey)
    put("upgrade_fingerprint", pendingUpgrade?.fingerprint?.value)
    put("upgrade_captured_at", pendingUpgrade?.fingerprint?.at)
    put("type", candidate.type.name)
    put("amount_fen", candidate.amountFen)
    put("transaction_date", date)
    put("saved_name", savedName)
    put("normalized_name", candidate.normalizedName)
    put("saved_category_id", savedCategoryId)
    put("saved_updated_at", savedUpdatedAt)
    put("has_merchant_name", candidate.hasMerchantName)
    put("is_third_party_proxy", candidate.isThirdPartyProxy)
    put("proxy_target", candidate.proxyTarget.name)
    put("captured_at", candidate.capturedAt)
}

internal object StoredTradeRefs {
    // 兼容 v7 的单值双列格式；多值带类型，避免不同来源的流水号相互覆盖。
    fun encode(refs: Set<TradeRefDigest>): String? = when (refs.size) {
        0 -> null
        1 -> refs.single().sha256
        else -> refs.joinToString(",") { "${it.kind}:${it.sha256}" }
    }

    fun decode(hash: String?, kind: String?): Set<TradeRefDigest> = when {
        hash == null -> emptySet()

        kind != null -> setOf(TradeRefDigest(TradeRefKind.valueOf(kind), hash))

        else -> hash.split(',').mapTo(mutableSetOf()) {
            TradeRefDigest(TradeRefKind.valueOf(it.substringBefore(':')), it.substringAfter(':'))
        }
    }
}

internal object StoredChannels {
    private val byName = CaptureChannel.entries.associateBy { it.name }

    fun parse(name: String?) = byName[name]

    fun primary(name: String?, names: String) =
        parse(name) ?: names.split(',').firstNotNullOfOrNull(::parse)

    fun merged(names: String, channel: CaptureChannel) =
        names.split(',').mapNotNull(::parse).toSet().ifEmpty { setOf(channel) }
}

private fun Cursor.record(): CaptureRecord? {
    fun text(key: String) = getString(getColumnIndexOrThrow(key))
    fun number(key: String) = getLong(getColumnIndexOrThrow(key))
    fun references(prefix: String) = StoredTradeRefs.decode(
        text("${prefix}trade_ref_hash"),
        text("${prefix}trade_ref_kind")
    )
    val merged = text("merged_channels")
    val channel = StoredChannels.primary(text("channel"), merged) ?: return null
    val candidate = DedupCandidate(
        text("event_id"), number("captured_at"), TransactionType.valueOf(text("type")),
        number("amount_fen"), channel, text("bank_code"),
        text("normalized_name"), number("has_merchant_name") != 0L,
        number("is_third_party_proxy") != 0L, ProxyTarget.valueOf(text("proxy_target")),
        StoredChannels.merged(merged, channel),
        text("stable_event_keys").lines().filter { it.isNotEmpty() }.toSet(),
        senderKey = text("sender_key"),
        tradeRefs = references(""),
        isRefund = number("is_refund") != 0L
    )
    val upgrade = StoredChannels.parse(text("upgrade_channel"))?.let { source ->
        PendingUpgrade(
            text("upgrade_name"), number("upgrade_category_id"), number("upgrade_updated_at"),
            text("upgrade_normalized_source"), source, text("upgrade_bank_code"),
            text("upgrade_sender_key"), text("upgrade_event_key"),
            CaptureFingerprint(text("upgrade_fingerprint"), number("upgrade_captured_at")),
            references("upgrade_")
        )
    }
    val claim = text("pending_body_hash")?.let {
        val source = SmsSource.valueOf(text("pending_sms_source"))
        val key = upgrade?.eventKey ?: candidate.eventKeys.singleOrNull()
        SmsClaim(it, number("pending_received_at"), source, key?.takeIf(::isSignalHash))
    }
    return CaptureRecord(
        candidate, text("ledger_epoch"), number("transaction_id"), text("saved_name"),
        number("saved_category_id"), number("saved_updated_at"), text("transaction_date"),
        number(
            "created_at"
        ),
        text("edit_token"), CaptureState.valueOf(text("state")), upgrade, claim
    )
}
