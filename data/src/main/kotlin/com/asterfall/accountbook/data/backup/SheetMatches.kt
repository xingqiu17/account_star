package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.NameRules
import java.io.DataOutputStream
import java.io.File
import java.util.BitSet
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive

private data class AmountKey(val date: String, val type: TransactionType, val amount: Long)

internal class SheetMatches {
    private val amounts = mutableMapOf<AmountKey, Int>()
    private val names = mutableMapOf<Pair<AmountKey, String>, Int>()

    fun add(date: String, type: TransactionType, amount: Long, normalizedName: String) {
        val key = AmountKey(date, type, amount)
        amounts.merge(key, 1, Int::plus)
        names.merge(key to normalizedName, 1, Int::plus)
    }

    private fun SheetEntry.key() = AmountKey(date, type, amount)

    private fun <K> MutableMap<K, Int>.consume(key: K): Boolean {
        val count = this[key] ?: return false
        if (count == 1) remove(key) else this[key] = count - 1
        return true
    }

    fun stage(raw: File, target: File, stage: SpreadsheetStage, context: CoroutineContext) {
        // 全文件先占用精确匹配，避免前面的异名行抢占后面同名行的额度。
        val exact = BitSet()
        if (names.isNotEmpty()) {
            raw.entries(stage.count) { index, row, _ ->
                context.ensureActive()
                val key = row.key()
                if (names.consume(key to NameRules.normalize(row.name))) {
                    exact.set(index)
                    amounts.consume(key)
                }
            }
        }
        DataOutputStream(target.outputStream().buffered()).use { output ->
            raw.entries(stage.count) { index, row, fallback ->
                context.ensureActive()
                val duplicate = exact[index] || amounts.consume(row.key())
                stage.record(row, fallback, duplicate)
                output.entry(row, duplicate)
            }
        }
    }
}
