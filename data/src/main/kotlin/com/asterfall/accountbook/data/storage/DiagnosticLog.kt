package com.asterfall.accountbook.data.storage

import com.asterfall.accountbook.domain.repository.DiagnosticEvent
import com.asterfall.accountbook.domain.repository.DiagnosticModule
import com.asterfall.accountbook.domain.repository.Diagnostics
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.io.File
import java.io.OutputStream
import java.util.ArrayDeque
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WEEK = 7L * 24 * 60 * 60 * 1000
private const val LIMIT = 2_000_000
private const val DISPLAY_LINES = 40
private const val MAX_LINE = 160
private val apiPattern = Regex("[1-9][0-9]{1,2}")
private val versionPattern = Regex("[0-9]{1,5}(\\.[0-9]{1,5}){2}")

// 只接受固定字段和枚举；任何附加字段、原始异常或被篡改的行都不会进入导出流。
private fun String.allowed(now: Long): Boolean {
    val fields = split(' ').iterator()
    val timestamp = fields.next().toLongOrNull() ?: return false
    fun next() = if (fields.hasNext()) fields.next() else ""
    val version = next()
    val api = next()
    val schema = next()
    val code = next()
    val module = next()
    val event = next()
    return timestamp in (now - WEEK)..now && startsWith("$timestamp ") && !fields.hasNext() &&
        versionPattern.matches(version) && apiPattern.matches(api) &&
        schema == "1" && AppError.entries.any { it.name == code } &&
        DiagnosticModule.entries.any { it.name == module } &&
        DiagnosticEvent.entries.any { it.name == event }
}

internal class DiagnosticLog(
    private val directory: () -> File,
    private val version: () -> String,
    private val api: Int,
    private val now: () -> Long
) {
    private val log get() = File(directory(), "events.log")
    private var expires = 0L

    @Synchronized
    fun record(module: DiagnosticModule, event: DiagnosticEvent, error: AppError) {
        runCatching {
            val time = now()
            val line = "$time ${version()} $api 1 ${error.name} ${module.name} ${event.name}"
            if (line.allowed(time)) {
                val file = log
                file.parentFile?.mkdirs()
                if (time >= expires || file.length() + line.length + 1 > LIMIT) {
                    compact(time, line.length + 1)
                }
                file.appendText("$line\n")
                expires = minOf(expires, time + WEEK + 1)
            }
        }
    }

    @Synchronized
    fun snapshot(): String = compact(now(), 0)

    private fun compact(time: Long, reserve: Int): String {
        val file = log
        val lines = ArrayDeque<String>()
        var size = reserve
        if (file.isFile) {
            file.useLines { rows ->
                rows.filter { it.length <= MAX_LINE && it.allowed(time) }.forEach { line ->
                    lines.addLast(line)
                    size += line.length + 1
                    while (size > LIMIT) size -= lines.removeFirst().length + 1
                }
            }
        }
        val text = buildString { lines.forEach { appendLine(it) } }
        if (file.isFile && file.length() != text.length.toLong()) file.writeText(text)
        expires =
            lines.peekFirst()?.substringBefore(' ')?.toLong()?.plus(WEEK + 1) ?: Long.MAX_VALUE
        return text
    }
}

internal class LocalDiagnostics(
    private val log: DiagnosticLog,
    private val scope: CoroutineScope,
    private val output: (String) -> OutputStream
) : Diagnostics {
    init {
        scope.launch { runCatching { log.snapshot() } }
    }

    override fun report(module: DiagnosticModule, event: DiagnosticEvent, error: AppError) {
        scope.launch { log.record(module, event, error) }
    }

    override suspend fun details(): String = withContext(Dispatchers.IO) {
        runCatching { log.snapshot().lines().takeLast(DISPLAY_LINES).joinToString("\n") }
            .getOrDefault("")
    }

    override suspend fun export(uri: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = log.snapshot().toByteArray()
            output(uri).use { it.write(bytes) }
            AppResult.Success(Unit)
        }.getOrElse { AppResult.Failure(AppError.BACKUP_IO) }
    }
}
