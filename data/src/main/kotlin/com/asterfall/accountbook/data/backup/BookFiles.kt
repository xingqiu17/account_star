package com.asterfall.accountbook.data.backup

import android.database.sqlite.SQLiteFullException
import android.system.ErrnoException
import android.system.OsConstants
import com.asterfall.accountbook.data.database.LedgerSession
import com.asterfall.accountbook.data.database.LedgerSessionManager
import com.asterfall.accountbook.data.database.Rejected
import com.asterfall.accountbook.data.database.error
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.data.storage.LedgerFault
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class Snapshot(val file: File, val info: BackupInfo, val hash: String)

internal class BookFiles(
    private val root: () -> File,
    val documents: BackupDocuments,
    val calendar: LedgerCalendar,
    val webp: WebpIconValidator = WebpIconValidator.android
) {
    fun inspect(file: File) = readArchive(file, calendar.today(), webp = webp)

    private val scratch get() = File(root(), "staging").apply { mkdirs() }
    private val recovery get() = File(root(), "recovery").apply { mkdirs() }

    fun temporary() = File.createTempFile("book", ".tmp", scratch)

    fun recoveryFile(key: String): File {
        if (!key.matches(Regex("[0-9a-f-]{36}_[0-9a-f]{64}"))) {
            throw Rejected(AppError.RECOVERY_MISSING)
        }
        return File(recovery, "$key.accountbook")
    }

    fun recovery(key: String): Snapshot {
        val file = recoveryFile(key)
        if (!file.isFile) throw Rejected(AppError.RECOVERY_MISSING)
        val digest = key.substringAfter('_')
        require(file.length() <= MAX_ARCHIVE && file.sha256() == digest)
        val info = inspect(file)
        return Snapshot(file, info, digest)
    }

    suspend fun createRecovery(session: LedgerSession): String {
        val temp = File.createTempFile("pending", ".tmp", recovery)
        try {
            val snapshot = capture(session, temp)
            val key = "${UUID.randomUUID()}_${snapshot.hash}"
            FileOutputStream(temp, true).use { it.fd.sync() }
            Files.move(temp.toPath(), recoveryFile(key).toPath(), StandardCopyOption.ATOMIC_MOVE)
            return key
        } finally {
            temp.delete()
        }
    }

    private suspend fun capture(session: LedgerSession, file: File): Snapshot {
        val source = DatabaseSnapshot(session.connection, currentCoroutineContext())
        val info = source.write(file, Instant.ofEpochMilli(calendar.nowMillis()))
        require(inspect(file) == info)
        return Snapshot(file, info, file.sha256())
    }

    suspend fun <T> snapshot(
        manager: LedgerSessionManager,
        session: LedgerSession,
        publish: suspend (Snapshot) -> T
    ): T {
        val file = temporary()
        return try {
            val fixed = manager.exclusive(session) { capture(session, file) }
            currentCoroutineContext().ensureActive()
            publish(fixed)
        } finally {
            file.delete()
        }
    }

    fun publish(snapshot: Snapshot, uri: String): DocumentRef {
        documents.write(uri, snapshot.file)
        val name = documents.name(uri)
        val document = DocumentRef(uri, name, snapshot.hash)
        if (verify(document) != snapshot.info) throw IOException()
        return document
    }

    fun verify(document: DocumentRef): BackupInfo {
        val local = temporary()
        return try {
            val hash = documents.open(document.uri).use { it.freeze(local) }
            if (hash != document.hash) throw IOException()
            inspect(local)
        } finally {
            local.delete()
        }
    }
}

internal suspend fun <T> protectedResult(block: suspend () -> T): AppResult<T> {
    val result = runCatching { block() }
    return result.fold({ AppResult.Success(it) }, { AppResult.Failure(it.backupError()) })
}

internal fun Throwable.backupError(): AppError = when (this) {
    is CancellationException, is Error -> throw this

    is Rejected -> error

    is LedgerFault -> problem.error()

    is BackupLimit -> AppError.BACKUP_LIMIT

    is SecurityException -> AppError.DIRECTORY_UNAVAILABLE

    is ZipException, is CharacterCodingException -> AppError.INVALID_BACKUP

    is SQLiteFullException -> AppError.NO_SPACE

    is IOException -> if ((cause as? ErrnoException)?.errno == OsConstants.ENOSPC) {
        AppError.NO_SPACE
    } else {
        AppError.BACKUP_IO
    }

    else -> AppError.INVALID_BACKUP
}
