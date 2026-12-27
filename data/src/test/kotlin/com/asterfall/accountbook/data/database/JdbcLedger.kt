package com.asterfall.accountbook.data.database

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

// JVM 仅适配生产迁移和暂存器使用的 SQLite 接口，实际语句、约束与回滚都交给 SQLite。
internal fun migratedLedger(test: (Connection, SupportSQLiteDatabase) -> Unit) {
    // 使用 SQLite 自动回收的临时库，满额恢复不把五十万笔和全部图片驻留内存。
    DriverManager.getConnection("jdbc:sqlite:").use { connection ->
        val db = connection.supportDatabase()
        db.execSQL("PRAGMA foreign_keys=ON")
        val schema = File("schemas/com.asterfall.accountbook.data.database.LedgerDatabase/1.json")
        var table = ""
        schema.forEachLine { line ->
            if ("\"tableName\":" in line) table = line.substringAfter(": \"").substringBefore('"')
            if ("\"createSql\":" in line) {
                val sql = line.substringAfter(": \"").substringBefore('"')
                db.execSQL(sql.replace("\${TABLE_NAME}", table))
            }
        }
        db.execSQL("INSERT INTO ledger_metadata VALUES(1,7,'local','point')")
        db.execSQL("INSERT INTO categories VALUES(1,'EXPENSE','甲','甲','meal',0,1)")
        db.execSQL("INSERT INTO categories VALUES(2,'INCOME','乙','乙','salary',1,1)")
        db.execSQL("INSERT INTO categories VALUES(3,'EXPENSE','丙','丙','game',1,0)")
        db.execSQL("INSERT INTO transactions VALUES(9,3,'测试','测试',123,'2026-01-01',1,1)")
        MIGRATION_1_2.migrate(db)
        MIGRATION_2_3.migrate(db)
        db.execSQL("INSERT INTO capture_mappings VALUES(1,'EXPENSE','A','a',NULL,3)")
        MIGRATION_3_4.migrate(db)
        test(connection, db)
    }
}

private inline fun <reified T> proxy(crossinline call: (String, Array<out Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        call(method.name, args.orEmpty())
    } as T

private fun Connection.supportDatabase() = proxy<SupportSQLiteDatabase> { name, args ->
    val sql = args.first() as String
    when (name) {
        "execSQL" -> createStatement().use { it.execute(sql) }
        "query" -> cursor(sql)
        "compileStatement" -> statement(sql)
        else -> error(name)
    }
}

private fun Connection.cursor(sql: String): Cursor {
    val query = createStatement()
    val rows = query.executeQuery(sql)
    return proxy { name, args ->
        val index = (args.firstOrNull() as? Int ?: 0) + 1
        when (name) {
            "moveToFirst", "moveToNext" -> rows.next()
            "getColumnIndexOrThrow" -> rows.findColumn(args.first() as String) - 1
            "getInt" -> rows.getInt(index)
            "getLong" -> rows.getLong(index)
            "getString" -> rows.getString(index)
            "getBlob" -> rows.getBytes(index)
            "isNull" -> rows.getObject(index) == null
            "close" -> query.close()
            else -> error(name)
        }
    }
}

private fun Connection.statement(sql: String): SupportSQLiteStatement {
    val query = prepareStatement(sql)
    return proxy { name, args ->
        when (name) {
            "bindLong", "bindString", "bindBlob", "bindNull" ->
                query.setObject(args.first() as Int, args.getOrNull(1))

            "executeInsert" -> query.executeUpdate().toLong()

            "executeUpdateDelete" -> query.executeUpdate()

            "close" -> query.close()

            else -> error(name)
        }
    }
}
