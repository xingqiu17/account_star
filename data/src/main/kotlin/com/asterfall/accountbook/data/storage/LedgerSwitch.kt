package com.asterfall.accountbook.data.storage

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.UUID

private val suffixes = listOf("", "-wal", "-shm", "-journal")

internal class LedgerSwitch(private val store: ActiveLedgerStore, val plan: OpenPlan.Switching) {
    private val root = store.local
    val staged = File(File(root, "staging"), plan.stagedName)
    private val database = store.database
    private val originals = suffixes.map { File(database.path + it) }

    fun prepare() {
        Files.createDirectories(requireNotNull(staged.parentFile).toPath())
        requireLedger(!staged.exists(), LedgerProblem.MISMATCH)
    }

    // 同一私有文件系统内逐个原子移动，主文件先移、回滚时最后还原。绝不以复制失败为由删库。
    fun preserveAndMark() {
        Files.createDirectories(requireNotNull(database.parentFile).toPath())
        val existing = originals.filterNot {
            Files.notExists(it.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
        requireLedger(existing.all { it.regular() }, LedgerProblem.UNAVAILABLE)
        val tag = "${System.currentTimeMillis()}_${UUID.randomUUID()}"
        val directory = File(File(root, "quarantine"), tag)
        Files.createDirectories(directory.toPath())
        val moved = mutableListOf<Pair<File, File>>()
        var marked = false
        try {
            existing.forEach { original ->
                val saved = File(directory, original.name)
                original.moveTo(saved)
                moved.add(original to saved)
            }
            store.switching(plan)
            marked = true
        } finally {
            if (!marked) moved.asReversed().forEach { (original, saved) -> saved.moveTo(original) }
        }
    }

    // 只接受指针指定的文件。主路径已有任何文件时，不用暂存库覆盖。
    fun finish(beforePublish: (String) -> Unit, verify: (File) -> Unit) {
        requireLedger(store.inspect() == plan, LedgerProblem.MISMATCH)
        if (Files.notExists(database.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            requireLedger(staged.regular(), LedgerProblem.INCOMPLETE)
            requireLedger(originals.none { it.exists() }, LedgerProblem.MISMATCH)
            verify(staged)
            requireLedger(File(staged.path + "-wal").length() == 0L, LedgerProblem.INCOMPLETE)
            staged.moveTo(database)
        }
        requireLedger(database.regular(), LedgerProblem.INCOMPLETE)
        verify(database)
        beforePublish(plan.id)
        store.complete(plan)
    }
}

private fun File.regular() = Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS)

private fun File.moveTo(destination: File) {
    requireLedger(
        Files.notExists(destination.toPath(), LinkOption.NOFOLLOW_LINKS),
        LedgerProblem.MISMATCH
    )
    Files.move(toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
}
