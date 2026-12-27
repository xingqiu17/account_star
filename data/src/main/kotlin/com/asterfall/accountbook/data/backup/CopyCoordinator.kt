package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.repository.BackupNames
import com.asterfall.accountbook.domain.repository.CopyRepository
import com.asterfall.accountbook.domain.repository.CopyState
import com.asterfall.accountbook.domain.repository.CopyStatus
import com.asterfall.accountbook.domain.repository.LedgerHandle
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val retryDelays = listOf(30_000L, 60_000L, 120_000L, 240_000L, 480_000L)

internal data class Published(val document: DocumentRef, val version: BookVersion)

internal interface CopySource {
    suspend fun version(handle: LedgerHandle): BookVersion
    fun current(handle: LedgerHandle): Boolean
    fun authorize(tree: String): String
    fun available(tree: String): Boolean = true
    fun verified(record: CopyRecord): Boolean
    suspend fun write(handle: LedgerHandle, record: CopyRecord): Published
    fun cleanup(tree: String, document: DocumentRef)
}

internal class CopyCoordinator(
    private val source: CopySource,
    private val records: CopyRecords,
    private val scope: CoroutineScope,
    private val now: () -> Long
) : CopyRepository {
    override val status = MutableStateFlow(CopyStatus())
    private val control = Mutex()
    private val publishing = Mutex()
    private var record = CopyRecord()
    private var active: LedgerHandle? = null
    private var wanted = BookVersion("", 0, "")
    private var timer: Job? = null
    private var firstChange: Long? = null
    var enqueue: (CopyTicket, Long) -> Unit = { _, _ -> }
    var report: (AppError) -> Unit = {}

    // 发布者从快照到清理一直持有此锁。暂停时不持有主库 gate，finally 必须恢复。
    suspend fun <T> paused(block: suspend () -> T): T = publishing.withLock { block() }

    override suspend fun activate(handle: LedgerHandle) {
        publishing.withLock {
            control.withLock {
                if (active === handle) return
                val result = protectedResult {
                    val version = source.version(handle)
                    val stored = records.read().forLedger(version.id)
                    if (attach(handle, stored, version)) {
                        val wait = (record.retryAt - now()).coerceIn(0, retryDelays.last())
                        schedule(wait, verify = true)
                    }
                }
                if (result is AppResult.Failure) {
                    status.value = CopyStatus(CopyState.BLOCKED, lastError = result.error)
                }
            }
        }
    }

    private suspend fun attach(
        handle: LedgerHandle,
        stored: CopyRecord,
        version: BookVersion
    ): Boolean {
        active = handle
        wanted = version
        timer?.cancel()
        firstChange = null
        record = stored
        val tree = stored.status.directoryUri
        if (tree == null) {
            status.value = stored.status
            return false
        }
        // 目录和文件验证完成前不能展示本机历史状态为已同步。
        status.value = stored.status.copy(state = CopyState.PENDING, lastSuccessAtMillis = null)
        if (!runCatching { source.available(tree) }.getOrDefault(false)) {
            failed(AppError.DIRECTORY_UNAVAILABLE)
        } else if (stored.status.state != CopyState.CURRENT) {
            status.value = stored.status
        }
        return record.status.state != CopyState.BLOCKED
    }

    suspend fun compensate(handle: LedgerHandle, ticket: CopyTicket) = publishing.withLock {
        val task = control.withLock claim@{
            val version = source.version(handle)
            val saved = records.read()
            if (!ticket.accepts(saved, version.id)) return@claim null
            val remaining = saved.retryAt - now()
            if (remaining > 0) {
                enqueue(ticket, remaining.coerceAtMost(retryDelays.last()))
                return@claim null
            }
            if (!attach(handle, saved, version)) return@claim null
            status.value = record.status.copy(state = CopyState.WRITING)
            CopyTask(handle, record, version, verify = true)
        }
        if (task != null) runTask(task)
    }

    override suspend fun configure(directory: String?) = protectedResult {
        paused {
            val next = if (directory == null) {
                CopyRecord()
            } else {
                val name = source.authorize(directory)
                CopyRecord(CopyStatus(CopyState.PENDING, directory, name))
            }
            control.withLock {
                val bound = next.forLedger(wanted.id)
                records.save(bound)
                timer?.cancel()
                firstChange = null
                record = bound
                status.value = bound.status
                if (directory != null) schedule(0)
            }
        }
    }

    // 只以整本 revision 判新；图标库独立增删与账目写入共用双代轮换，不按账目数过滤。
    suspend fun onLedgerChanged(ledgerId: String, revision: Long, handle: LedgerHandle? = null) {
        if (handle != null) activate(handle)
        control.withLock {
            val target = if (handle != null) wanted.id else ledgerId
            if (target.isEmpty() || target != wanted.id || revision <= wanted.revision) {
                return@withLock
            }
            wanted = wanted.copy(revision = revision)
            val state = status.value.state
            if (state == CopyState.DISABLED || state == CopyState.BLOCKED) return@withLock
            val time = now()
            val first = firstChange ?: time
            firstChange = first
            if (state != CopyState.WRITING && state != CopyState.RETRY) {
                schedule(BackupNames.due(first, time) - time)
            }
        }
    }

    override fun retry() {
        scope.launch {
            control.withLock {
                if (record.status.directoryUri != null && status.value.state != CopyState.WRITING) {
                    record = record.copy(status = record.status.copy(retryCount = 0), retryAt = 0)
                    schedule(0)
                }
            }
        }
    }

    private suspend fun schedule(wait: Long, verify: Boolean = false) {
        timer?.cancel()
        if (status.value.state != CopyState.RETRY || wait == 0L) {
            record = record.copy(status = record.status.copy(state = CopyState.PENDING))
        }
        status.value = record.status
        protectedResult { records.save(record) }
        val ticket = CopyTicket(wanted.id, record.target, record.status.retryCount)
        runCatching { enqueue(ticket, wait) }
        timer = scope.launch {
            delay(wait.coerceAtLeast(0))
            publishing.withLock {
                val task = control.withLock {
                    timer = null
                    firstChange = null
                    val handle = active ?: return@launch
                    if (!source.current(handle)) return@launch
                    status.value = record.status.copy(state = CopyState.WRITING)
                    CopyTask(handle, record, wanted, verify)
                }
                runTask(task)
            }
        }
    }

    private suspend fun runTask(task: CopyTask) {
        val result = protectedResult {
            val candidate = task.produce(source)
            control.withLock {
                currentCoroutineContext().ensureActive()
                if (!task.matches(active, record, source)) return@withLock null
                val next = task.updated(candidate, wanted.revision, now())
                records.save(next)
                record = next
                status.value = next.status
                if (next.status.state == CopyState.PENDING) schedule(0)
                task.obsolete(next)
            }
        }
        when (result) {
            is AppResult.Success -> result.data?.let { old ->
                runCatching {
                    source.cleanup(requireNotNull(task.initial.status.directoryUri), old)
                }
            }

            is AppResult.Failure -> control.withLock {
                if (task.matches(active, record, source)) failed(result.error)
            }
        }
    }

    private suspend fun failed(error: AppError) {
        val attempt = record.status.retryCount
        val wait = retryDelays.getOrNull(attempt)
        val blocked = error == AppError.DIRECTORY_UNAVAILABLE || error == AppError.NO_SPACE
        val state = if (blocked || wait == null) CopyState.BLOCKED else CopyState.RETRY
        report(error)
        val unavailable = error == AppError.DIRECTORY_UNAVAILABLE
        val failure = record.status.copy(
            state = state,
            retryCount = if (state == CopyState.RETRY) attempt + 1 else attempt,
            lastError = error,
            lastSuccessAtMillis = record.status.lastSuccessAtMillis.takeUnless { unavailable },
            syncedRevision = record.status.syncedRevision.takeUnless { unavailable }
        )
        record = record.copy(status = failure, retryAt = now() + (wait ?: 0L))
        status.value = failure
        protectedResult { records.save(record) }
        if (state == CopyState.RETRY) schedule(requireNotNull(wait))
    }
}

private fun CopyRecord.forLedger(id: String): CopyRecord {
    if (status.directoryUri == null || status.ledgerId == id) return this
    return CopyRecord(CopyStatus(CopyState.PENDING, status.directoryUri, status.directoryName, id))
}

private class CopyTask(
    val handle: LedgerHandle,
    val initial: CopyRecord,
    val version: BookVersion,
    val verify: Boolean
) {
    private var rotation = initial

    fun matches(active: LedgerHandle?, record: CopyRecord, source: CopySource) =
        handle === active && record.target == initial.target && source.current(handle)

    suspend fun produce(source: CopySource): Published? {
        if (!source.available(
                requireNotNull(initial.status.directoryUri)
            )
        ) {
            throw SecurityException()
        }
        if (initial.latest != null) {
            val valid = source.verified(initial)
            if (verify && valid && initial.status.covers(version.id, version.revision)) return null
            // 最新文件缺失或已被外部修改时，不能让它挤掉仍可恢复的上一代。
            if (!valid) rotation = initial.copy(latest = initial.previous, previous = null)
        }
        val result = source.write(handle, initial)
        require(result.version.id == version.id)
        return result
    }

    fun updated(candidate: Published?, wanted: Long, time: Long): CopyRecord {
        if (candidate == null) {
            val state = if (version.revision == wanted) CopyState.CURRENT else CopyState.PENDING
            return initial.copy(
                status = initial.status.copy(state = state, lastError = null, retryCount = 0)
            )
        }
        return rotation.published(candidate.document, candidate.version, time, wanted)
    }

    fun obsolete(next: CopyRecord): DocumentRef? = initial.previous?.takeUnless {
        it.uri == next.latest?.uri || it.uri == next.previous?.uri
    }
}
