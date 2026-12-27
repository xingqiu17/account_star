package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow

data class BookCounts(
    val income: Long,
    val expense: Long,
    val categories: Long,
    val mappings: Long = 0L,
    val customIcons: Long = 0L
)

data class BackupInfo(val exportedAt: Instant, val sourceRevision: Long, val counts: BookCounts)

data class BackupPreview(
    val token: String,
    val source: BackupInfo,
    val ledgerId: String,
    val revision: Long,
    val current: BookCounts
)

data class BookInfo(val counts: BookCounts, val recovery: BackupInfo?, val recoveryError: AppError?)

data class RecoveryPreview(val token: String, val source: BackupInfo)

interface FaultRecovery {
    suspend fun preview(uri: String): AppResult<RecoveryPreview>
    suspend fun recover(preview: RecoveryPreview): AppResult<Unit>
    suspend fun discard(preview: RecoveryPreview)
}

enum class DiagnosticModule { LEDGER, RECOVERY, COPY, WORKER }
enum class DiagnosticEvent { OPEN, INVALIDATED, PREVIEW, SWITCH, SYNC, PERMISSION }

interface Diagnostics {
    fun report(module: DiagnosticModule, event: DiagnosticEvent, error: AppError)
    suspend fun details(): String
    suspend fun export(uri: String): AppResult<Unit>
}

interface BackupRepository {
    suspend fun inspect(handle: LedgerHandle): AppResult<BookInfo>
    suspend fun export(handle: LedgerHandle, uri: String): AppResult<String>
    suspend fun preview(handle: LedgerHandle, uri: String?): AppResult<BackupPreview>
    suspend fun replace(handle: LedgerHandle, preview: BackupPreview): AppResult<Unit>
    suspend fun discard(preview: BackupPreview)
}

enum class CopyState { DISABLED, PENDING, WRITING, CURRENT, RETRY, BLOCKED }

data class CopyStatus(
    val state: CopyState = CopyState.DISABLED,
    val directoryUri: String? = null,
    val directoryName: String? = null,
    val ledgerId: String? = null,
    val syncedRevision: Long? = null,
    val lastSuccessAtMillis: Long? = null,
    val latestFileName: String? = null,
    val previousFileName: String? = null,
    val lastError: AppError? = null,
    val retryCount: Int = 0
) {
    val failed get() = state == CopyState.RETRY || state == CopyState.BLOCKED
    fun covers(id: String, revision: Long) = ledgerId == id && syncedRevision == revision
}

interface CopyRepository {
    val status: StateFlow<CopyStatus>
    suspend fun activate(handle: LedgerHandle)
    suspend fun configure(directory: String?): AppResult<Unit>
    fun retry()
}

object BackupNames {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)
        .withZone(ZoneOffset.ofHours(8))

    fun excel(now: Instant) = "账本导出_${stamp.format(now)}.xlsx"

    fun manual(now: Instant) = "账本备份_${stamp.format(now)}.accountbook"

    fun automatic(info: BackupInfo, existing: Set<String>): String {
        val base = "记账星自动副本_${stamp.format(info.exportedAt)}_r${info.sourceRevision}"
        var name = "$base.accountbook"
        var suffix = 1
        while (name in existing) name = "${base}_${suffix++}.accountbook"
        return name
    }

    fun due(first: Long, latest: Long) = minOf(latest + QUIET_MS, first + MAX_WAIT_MS)

    private const val QUIET_MS = 3_000L
    private const val MAX_WAIT_MS = 15_000L
}
