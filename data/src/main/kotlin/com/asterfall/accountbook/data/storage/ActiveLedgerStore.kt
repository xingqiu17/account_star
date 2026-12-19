package com.asterfall.accountbook.data.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.UUID

internal sealed interface OpenPlan {
    data object Fresh : OpenPlan
    data class Existing(val id: String, val pending: Boolean) : OpenPlan
    data class Switching(val id: String, val stagedName: String) : OpenPlan
}

internal enum class LedgerProblem {
    INCOMPLETE,
    INVALID_LOCATOR,
    MISMATCH,
    UNAVAILABLE,
    NO_SPACE,
    CORRUPT,
    UNSUPPORTED_VERSION,
    MIGRATION_FAILED,
    STALE_SESSION
}

// 仅保留异常类型，避免把系统异常内的文件路径或 SQL 参数传到上层。
internal class LedgerFault(val problem: LedgerProblem, source: Throwable? = null) :
    RuntimeException(problem.name) {
    val sourceType = source?.javaClass?.simpleName
}

internal fun requireLedger(condition: Boolean, problem: LedgerProblem) {
    if (!condition) throw LedgerFault(problem)
}

internal class ActiveLedgerStore(
    val database: File,
    private val records: File,
    internal val local: File
) {
    private val locator = File(records, "active")
    private val marker = File(local, "used")

    // 无法列目录和目录为空是两种状态。只有三处都确认没有痕迹才能建库。
    fun inspect(): OpenPlan {
        val files = contents(requireNotNull(database.parentFile))
        val pointers = contents(records)
        val history = contents(local)
        if (locator !in pointers) {
            val prior = files.any { it.name.startsWith(database.name) }
            if (prior || pointers.isNotEmpty() || history.isNotEmpty()) {
                throw LedgerFault(LedgerProblem.INCOMPLETE)
            }
            return OpenPlan.Fresh
        }
        val plan = readLocator()
        val missing = database !in files || !database.isRegular() || database.length() == 0L
        if (plan !is OpenPlan.Switching && missing) {
            throw LedgerFault(LedgerProblem.INCOMPLETE)
        }
        return plan
    }

    fun begin(id: String) {
        if (inspect() != OpenPlan.Fresh) throw LedgerFault(LedgerProblem.MISMATCH)
        Files.createFile(marker.toPath())
        writeLocator("pending", id)
    }

    // 调用方已按库内元数据复核身份。换机时定位记录随库恢复，本机标记需重建。
    fun publish(id: String) {
        val plan = inspect()
        if (plan !is OpenPlan.Existing || plan.id != id) throw LedgerFault(LedgerProblem.MISMATCH)
        if (!marker.exists()) Files.createFile(marker.toPath())
        if (plan.pending) writeLocator("active", id)
    }

    fun switching(plan: OpenPlan.Switching) {
        require(plan.stagedName == "restore-${plan.id}.db")
        contents(records)
        writeLocator("switching", plan.id, ":${plan.stagedName}")
    }

    fun complete(plan: OpenPlan.Switching) {
        requireLedger(inspect() == plan && database.isRegular(), LedgerProblem.MISMATCH)
        if (!marker.exists()) Files.createFile(marker.toPath())
        requireLedger(marker.isRegular(), LedgerProblem.UNAVAILABLE)
        writeLocator("active", plan.id)
    }

    private fun contents(directory: File): List<File> {
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw LedgerFault(LedgerProblem.UNAVAILABLE)
        }
        return directory.listFiles()?.toList() ?: throw LedgerFault(LedgerProblem.UNAVAILABLE)
    }

    private fun File.isRegular() = Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun readLocator(): OpenPlan {
        if (!locator.isRegular() || locator.length() !in 1..MAX_BYTES) {
            throw LedgerFault(LedgerProblem.INVALID_LOCATOR)
        }
        val text = locator.readText()
        val switching = SWITCHING.matchEntire(text)
        if (switching != null) {
            return OpenPlan.Switching(switching.groupValues[1], switching.groupValues[2])
        }
        val match =
            RECORD.matchEntire(text)
                ?: throw LedgerFault(LedgerProblem.INVALID_LOCATOR)
        return OpenPlan.Existing(match.groupValues[2], match.groupValues[1] == "pending")
    }

    private fun writeLocator(state: String, id: String, suffix: String = "") {
        require(UUID.fromString(id).toString() == id)
        val staged = File.createTempFile("active-", ".tmp", records)
        FileOutputStream(staged).use {
            it.write("$state:$id$suffix".toByteArray())
            it.fd.sync()
        }
        Files.move(
            staged.toPath(),
            locator.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
        )
    }

    private companion object {
        const val MAX_BYTES = 128L
        const val ID = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"
        val RECORD = Regex("(pending|active):($ID)")
        val SWITCHING = Regex("switching:($ID):(restore-\\1\\.db)")
    }
}
