package com.asterfall.accountbook.data.database

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

// 主库已提交，清理失败只推迟本机防重同步；普通访问的 replay 必须继续抛错。
internal fun finishCaptureSync(sync: () -> Unit) {
    runCatching(sync)
}

internal fun AutoCaptureStore.replay(epoch: String) = transitions.replay(epoch) {
        chain,
        replacedAt
    ->
    update {
        if (replacedAt != null) {
            CaptureStoreV6.clear(::execSQL)
            execSQL("UPDATE capture_meta SET replaced_at=? WHERE id=1", arrayOf(replacedAt))
        } else {
            for ((previous, next) in chain) {
                CaptureStoreV6.advance { execSQL(it, arrayOf(next, previous)) }
            }
        }
    }
}

internal fun AutoCaptureStore.checkedUpdate(epoch: String, action: SQLiteDatabase.() -> Unit) {
    replay(epoch)
    update(action)
}

// 由账本独占锁串行调用。每行是恢复代，整本替换的目标代另附替换时间。
internal class CaptureTransitions(directory: File) {
    private val file = File(directory, "capture_epoch_transitions.log")
    private val pending = File(directory, "capture_pending_replacement")

    // Q71 的新账本身份独立于旧恢复代。发布前不能覆盖旧账本尚未完成的迁移。
    fun pendingReplacement(targetLedgerId: String) {
        persist(pending, "$targetLedgerId\t${System.currentTimeMillis()}")
    }

    private fun adoptReplacement(epoch: String) {
        if (Files.notExists(pending.toPath())) return
        val marker = pending.readText()
        val target = marker.substringBefore('\t')
        val replacedAt = marker.substringAfter('\t').toLong()
        if (target == epoch.substringBefore('|')) {
            // 先原子接入常规替换日志，再删除预写标记，任一步中断均可重试。
            persist(file, "$epoch\t$replacedAt")
            Files.delete(pending.toPath())
        }
    }

    private fun committed(epoch: String): List<String> {
        if (Files.notExists(file.toPath())) return listOf(epoch)
        val chain = file.readLines()
        val end = chain.indexOfLast { it.substringBefore('\t') == epoch }
        // 仅末项可能是未提交的主库事务；未知恢复代不能继续清理。
        check(end >= 0 && end >= chain.lastIndex - 1 && chain.none { it.isBlank() })
        return chain.take(end + 1)
    }

    fun prepare(previous: String, next: String, replacedAt: Long? = null) {
        val target = if (replacedAt == null) next else "$next\t$replacedAt"
        adoptReplacement(previous)
        persist(file, (committed(previous) + target).joinToString("\n"))
    }

    private fun persist(destination: File, content: String) {
        val temp = File(destination.parentFile, "${destination.name}.tmp")
        temp.outputStream().use {
            it.write(content.toByteArray())
            it.fd.sync()
        }
        Files.move(temp.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun replay(epoch: String, migrate: (List<Pair<String, String>>, Long?) -> Unit) {
        adoptReplacement(epoch)
        if (Files.notExists(file.toPath())) return
        val chain = committed(epoch)
        val replacement = chain.lastOrNull { '\t' in it }?.substringAfter('\t')?.toLong()
        if (replacement != null) {
            migrate(emptyList(), replacement)
        } else if (chain.size > 1) {
            migrate(chain.zipWithNext(), null)
        }
        Files.deleteIfExists(file.toPath())
    }
}
