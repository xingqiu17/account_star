package com.asterfall.accountbook.data.database

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.asterfall.accountbook.domain.model.CaptureChannel
import com.asterfall.accountbook.domain.model.DedupCandidate
import com.asterfall.accountbook.domain.model.ParsedCapture
import com.asterfall.accountbook.domain.model.ProxyTarget
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.CaptureDedupPolicy.WINDOW_MILLIS
import java.io.File
import java.util.concurrent.TimeUnit

private val retentionMillis = TimeUnit.DAYS.toMillis(7)

internal fun captureCutoff(now: Long) = now - retentionMillis

internal fun captureWindow(at: Long) = (at - WINDOW_MILLIS)..(at + WINDOW_MILLIS)

internal fun fingerprintActive(stored: Long, undone: Boolean, at: Long, now: Long) =
    if (undone) stored in (now - WINDOW_MILLIS)..now else stored in captureWindow(at)

internal interface CaptureHistory {
    fun prune(epoch: String, now: Long)
    fun pending(epoch: String): List<CaptureRecord>
    fun exact(epoch: String, entry: ParsedCapture, now: Long): Boolean
    fun candidates(epoch: String, entry: ParsedCapture): List<CaptureRecord>
    fun find(epoch: String, event: String): CaptureRecord?
    fun save(record: CaptureRecord, fingerprint: CaptureFingerprint? = null)
    fun discard(record: CaptureRecord)
    fun undo(record: CaptureRecord, now: Long)
}

private const val STORE_VERSION = 5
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

internal class AutoCaptureStore(context: Context, internal val file: File) :
    SQLiteOpenHelper(context, file.absolutePath, null, STORE_VERSION),
    CaptureHistory {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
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
        db.execSQL(
            """CREATE TABLE capture_fingerprints(fingerprint TEXT NOT NULL,event_id TEXT NOT NULL,
                captured_at INTEGER NOT NULL,PRIMARY KEY(fingerprint,event_id))"""
        )
        db.execSQL("CREATE INDEX capture_time ON capture_records(captured_at)")
        db.execSQL(META)
        db.execSQL("INSERT INTO capture_meta(id) VALUES(1)")
    }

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
        if (oldVersion < STORE_VERSION) CaptureStoreV5.migrateFromV4(db::execSQL)
    }

    override fun prune(epoch: String, now: Long) = update {
        val expired = "ledger_epoch<>? OR (captured_at<? AND state IN ('COMMITTED','UNDONE')) " +
            "OR (SELECT pending_clear FROM capture_meta WHERE id=1)=1"
        delete("capture_records", expired, arrayOf(epoch, captureCutoff(now).toString()))
        delete("capture_fingerprints", ORPHAN, null)
        execSQL("UPDATE capture_meta SET pending_clear=0 WHERE id=1 AND pending_clear=1")
    }

    override fun exact(epoch: String, entry: ParsedCapture, now: Long): Boolean {
        val sql = """SELECT f.captured_at,r.state FROM capture_fingerprints f
            JOIN capture_records r USING(event_id) WHERE r.ledger_epoch=? AND f.fingerprint=?
            AND r.state IN ('COMMITTED','UNDONE')"""
        return readableDatabase.rawQuery(sql, arrayOf(epoch, entry.exactFingerprint)).use { rows ->
            while (rows.moveToNext()) {
                val undone = rows.getString(1) == "UNDONE"
                if (fingerprintActive(rows.getLong(0), undone, entry.timestampMillis, now)) {
                    return@use true
                }
            }
            false
        }
    }

    override fun candidates(epoch: String, entry: ParsedCapture): List<CaptureRecord> {
        val window = captureWindow(entry.timestampMillis)
        return queryRecords(
            "ledger_epoch=? AND state='COMMITTED' AND type=? AND amount_fen=? " +
                "AND captured_at BETWEEN ? AND ? ORDER BY captured_at DESC",
            epoch,
            entry.type.name,
            entry.amountFen.toString(),
            window.first.toString(),
            window.last.toString()
        )
    }

    override fun find(epoch: String, event: String) =
        queryRecords("ledger_epoch=? AND event_id=? AND state='COMMITTED'", epoch, event)
            .singleOrNull()

    override fun pending(epoch: String) = queryRecords(
        "ledger_epoch=? AND state IN ('PENDING_INSERT','PENDING_UPGRADE','PENDING_UNDO')",
        epoch
    )

    override fun save(record: CaptureRecord, fingerprint: CaptureFingerprint?) = update {
        if (record.state == CaptureState.PENDING_INSERT && fingerprint != null) {
            insertOrThrow("capture_records", null, record.values())
        } else {
            replaceSnapshot(record)
        }
        if (fingerprint != null) {
            val sql = "INSERT OR IGNORE INTO capture_fingerprints VALUES(?,?,?)"
            val args = arrayOf<Any>(fingerprint.value, record.eventId, fingerprint.at)
            execSQL(sql, args)
        }
    }

    override fun discard(record: CaptureRecord) = update {
        val where = "ledger_epoch=? AND event_id=? AND state='PENDING_INSERT'"
        if (delete("capture_records", where, arrayOf(record.epoch, record.eventId)) == 1) {
            delete("capture_fingerprints", "event_id=?", arrayOf(record.eventId))
        }
    }

    override fun undo(record: CaptureRecord, now: Long) = update {
        replaceSnapshot(record.copy(state = CaptureState.UNDONE))
        val sql = "UPDATE capture_fingerprints SET captured_at=? WHERE event_id=?"
        execSQL(sql, arrayOf<Any>(now, record.eventId))
    }
}

internal fun AutoCaptureStore.afterReplacement() {
    if (!file.exists()) return
    runCatching {
        writableDatabase.execSQL("UPDATE capture_meta SET pending_clear=1 WHERE id=1")
        update {
            delete("capture_fingerprints", null, null)
            delete("capture_records", null, null)
            execSQL("UPDATE capture_meta SET pending_clear=0 WHERE id=1")
        }
    }
}

internal fun AutoCaptureStore.advanceEpoch(previous: String, next: String) {
    if (!file.exists() || previous == next) return
    runCatching {
        update {
            execSQL(
                "UPDATE capture_records SET ledger_epoch=? WHERE ledger_epoch=?",
                arrayOf(next, previous)
            )
        }
    }
}

private fun SQLiteOpenHelper.queryRecords(where: String, vararg args: String): List<CaptureRecord> =
    readableDatabase.rawQuery("SELECT * FROM capture_records WHERE $where", args).use { cursor ->
        buildList { while (cursor.moveToNext()) cursor.record()?.let { add(it) } }
    }

private fun SQLiteDatabase.replaceSnapshot(record: CaptureRecord) {
    val args = arrayOf(record.epoch, record.eventId)
    check(update("capture_records", record.values(), "ledger_epoch=? AND event_id=?", args) == 1)
}

private fun SQLiteOpenHelper.update(action: SQLiteDatabase.() -> Unit) {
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
    val merged = text("merged_channels")
    val channel = StoredChannels.primary(text("channel"), merged) ?: return null
    val candidate = DedupCandidate(
        text("event_id"), number("captured_at"), TransactionType.valueOf(text("type")),
        number("amount_fen"), channel, text("bank_code"),
        text("normalized_name"), number("has_merchant_name") != 0L,
        number("is_third_party_proxy") != 0L, ProxyTarget.valueOf(text("proxy_target")),
        StoredChannels.merged(merged, channel),
        text("stable_event_keys").lines().filter { it.isNotEmpty() }.toSet(),
        senderKey = text("sender_key")
    )
    val upgrade = StoredChannels.parse(text("upgrade_channel"))?.let { source ->
        PendingUpgrade(
            text("upgrade_name"), number("upgrade_category_id"), number("upgrade_updated_at"),
            text("upgrade_normalized_source"), source, text("upgrade_bank_code"),
            text("upgrade_sender_key"), text("upgrade_event_key"),
            CaptureFingerprint(text("upgrade_fingerprint"), number("upgrade_captured_at"))
        )
    }
    return CaptureRecord(
        candidate, text("ledger_epoch"), number("transaction_id"), text("saved_name"),
        number("saved_category_id"), number("saved_updated_at"), text("transaction_date"),
        number("created_at"), text("edit_token"), CaptureState.valueOf(text("state")), upgrade
    )
}
