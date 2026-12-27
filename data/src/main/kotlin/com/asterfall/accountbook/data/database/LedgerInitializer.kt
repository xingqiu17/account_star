package com.asterfall.accountbook.data.database

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.data.storage.LedgerProblem
import com.asterfall.accountbook.data.storage.requireLedger
import com.asterfall.accountbook.domain.rule.NameRules

private const val MAPPING_SCHEMA_VERSION = 3
private const val ICON_SCHEMA_VERSION = 4

private const val ICON_COLUMNS = 3

internal enum class BootstrapMode { FRESH, EXISTING, RECOVERY }

internal class LedgerInitializer(private val ledgerId: String, private val mode: BootstrapMode) :
    RoomDatabase.Callback() {
    // 与 Room 建表和 user_version 更新共用打开器的同一事务。
    override fun onCreate(db: SupportSQLiteDatabase) {
        check(db.inTransaction() && mode != BootstrapMode.EXISTING)
        db.execSQL(
            "INSERT INTO ledger_metadata(id,revision,ledger_id,recovery_key) VALUES(1,0,?,'')",
            arrayOf(ledgerId)
        )
        if (mode != BootstrapMode.FRESH) return
        val sql = """INSERT INTO categories
            (type,name,normalized_name,icon_key,original_icon_key,is_preset,is_enabled,sort_order)
            VALUES(?,?,?,?,?,1,?,?)"""
        for ((preset, order) in PresetCategories.ordered) {
            db.execSQL(
                sql,
                arrayOf<Any>(
                    preset.type.name,
                    preset.name,
                    NameRules.normalize(preset.name),
                    preset.iconKey,
                    preset.iconKey,
                    if (preset.isEnabled) 1 else 0,
                    order
                )
            )
        }
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        verifyIdentity(db, ledgerId)
        db.query("PRAGMA foreign_key_check").use {
            if (it.moveToFirst()) throw LedgerFault(LedgerProblem.CORRUPT)
        }
    }
}

// Room 的身份哈希仍可能留在结构已损坏的库中。禁止通过重开补建缺失对象。
internal fun verifySchemaObjects(db: SupportSQLiteDatabase, version: Int = db.version) {
    if (version >= 2) {
        val sql = """SELECT 1 FROM pragma_table_info('categories') WHERE name='sort_order'
            AND type='INTEGER' AND "notnull"=1 AND dflt_value='0'"""
        db.query(sql).use { requireLedger(it.moveToFirst(), LedgerProblem.CORRUPT) }
    }
    val required = mutableSetOf(
        "table:room_master_table",
        "table:ledger_metadata",
        "table:categories",
        "table:transactions",
        "index:uq_categories_type_name",
        "index:idx_transactions_date_order",
        "index:idx_transactions_category_date",
        "index:idx_transactions_category_name_date"
    )
    if (version >= MAPPING_SCHEMA_VERSION) {
        required += "table:capture_mappings"
        required += "index:uq_capture_mappings_type_source"
        required += "index:idx_capture_mappings_category"
    }
    if (version >= ICON_SCHEMA_VERSION) {
        required += "table:custom_icons"
        required += "index:uq_custom_icons_sha256"
        val sql = """SELECT name FROM pragma_table_info('categories')
            WHERE type='TEXT' AND "notnull"=1 AND (
                (name='original_icon_key' AND dflt_value=quote('')) OR
                (name IN ('icon_display_mode','original_icon_display_mode')
                    AND dflt_value=quote('FOLLOW_THEME')))"""
        db.query(sql).use { requireLedger(it.count == ICON_COLUMNS, LedgerProblem.CORRUPT) }
    }
    db.query("SELECT type || ':' || name FROM sqlite_master").use { rows ->
        val objects = buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
        requireLedger(objects.containsAll(required), LedgerProblem.CORRUPT)
    }
}

internal fun verifyIdentity(db: SupportSQLiteDatabase, id: String) {
    db.query("SELECT id, ledger_id, revision FROM ledger_metadata").use {
        if (!it.moveToFirst() || it.getLong(0) != 1L || it.getLong(2) < 0L) {
            throw LedgerFault(LedgerProblem.CORRUPT)
        }
        requireLedger(it.getString(1) == id, LedgerProblem.MISMATCH)
        requireLedger(!it.moveToNext(), LedgerProblem.CORRUPT)
    }
}
