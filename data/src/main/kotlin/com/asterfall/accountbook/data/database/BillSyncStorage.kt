package com.asterfall.accountbook.data.database

import com.asterfall.accountbook.domain.model.BillSyncProvider
import com.asterfall.accountbook.domain.model.BillSyncState
import com.asterfall.accountbook.domain.model.CaptureChannel

internal object CaptureStoreV8 {
    const val WECHAT_SINCE = "wechat_a11y_since"

    fun migrateFromV7(execute: (String) -> Unit) {
        execute("ALTER TABLE capture_watermark ADD COLUMN $WECHAT_SINCE INTEGER NOT NULL DEFAULT 0")
        execute(
            """CREATE TABLE bill_sync_state(provider TEXT PRIMARY KEY,ledger_epoch TEXT NOT NULL,
                history_start_at INTEGER NOT NULL,last_complete_at INTEGER NOT NULL,
                head_markers TEXT NOT NULL)"""
        )
        execute(
            """CREATE TABLE bill_sync_tombstones(event_key TEXT PRIMARY KEY,ledger_epoch TEXT NOT NULL,
                provider TEXT NOT NULL,state TEXT NOT NULL,created_at INTEGER NOT NULL)"""
        )
    }
}

internal interface BillSyncStorage {
    fun load(epoch: String, provider: BillSyncProvider): BillSyncState?
    fun write(state: BillSyncState)
    fun contains(epoch: String, key: String): Boolean
}

internal class SqlBillSyncStorage(private val store: AutoCaptureStore) : BillSyncStorage {
    override fun load(epoch: String, provider: BillSyncProvider): BillSyncState? {
        val sql = "SELECT history_start_at,last_complete_at,head_markers FROM bill_sync_state " +
            "WHERE ledger_epoch=? AND provider=?"
        return store.checkedDatabase(epoch).rawQuery(sql, arrayOf(epoch, provider.name)).use {
            if (!it.moveToFirst()) return@use null
            val markers = it.getString(2).lines().filter(String::isNotEmpty)
            BillSyncState(provider, epoch, it.getLong(0), it.getLong(1), markers)
        }
    }

    override fun write(state: BillSyncState) = with(state) {
        val args = arrayOf<Any>(
            provider.name,
            ledgerEpoch,
            historyStartAt,
            lastCompleteAt,
            headMarkers.joinToString("\n")
        )
        store.checkedDatabase(ledgerEpoch).execSQL(
            "INSERT OR REPLACE INTO bill_sync_state VALUES(?,?,?,?,?)",
            args
        )
    }

    override fun contains(epoch: String, key: String): Boolean {
        val sql = "SELECT 1 FROM bill_sync_tombstones WHERE ledger_epoch=? AND event_key=?"
        return store.checkedDatabase(epoch).rawQuery(sql, arrayOf(epoch, key)).use {
            it.moveToFirst()
        }
    }
}

internal val CaptureChannel.billProvider: BillSyncProvider?
    get() = BillSyncProvider.entries.find { it.channel == this }

// 混合快照也含通知、短信等摘要。只有本次消费的账单键能新建墓碑；撤销只更新已有键。
internal fun CaptureRecord.saveBillKeys(
    consumed: Consumption?,
    execute: (String, Array<Any>) -> Unit
) {
    if (state != CaptureState.COMMITTED && state != CaptureState.UNDONE) return
    val provider = consumed?.billProvider
    if (provider != null) {
        val args = arrayOf<Any>(
            requireNotNull(consumed.hash),
            epoch,
            provider.name,
            state.name,
            consumed.at
        )
        execute("INSERT OR REPLACE INTO bill_sync_tombstones VALUES(?,?,?,?,?)", args)
    }
    if (state == CaptureState.UNDONE && candidate.mergedChannels.any { it.billProvider != null }) {
        val sql = "UPDATE bill_sync_tombstones SET state='UNDONE' " +
            "WHERE ledger_epoch=? AND event_key=?"
        for (key in candidate.eventKeys) execute(sql, arrayOf(epoch, key))
    }
}
