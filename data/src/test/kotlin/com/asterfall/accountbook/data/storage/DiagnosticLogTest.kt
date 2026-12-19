package com.asterfall.accountbook.data.storage

import com.asterfall.accountbook.domain.repository.DiagnosticEvent
import com.asterfall.accountbook.domain.repository.DiagnosticModule
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticLogTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1_800_000_000_000L
    private val log = DiagnosticLog({ temp.root }, { "1.0.0" }, 35) { time }
    private fun record() =
        log.record(DiagnosticModule.LEDGER, DiagnosticEvent.OPEN, AppError.LEDGER_CORRUPT)

    @Test
    fun exportRevalidatesEveryFieldAndIgnoresInjectedText() = runTest {
        record()
        val expected = "$time 1.0.0 35 1 LEDGER_CORRUPT LEDGER OPEN\n"
        val file = File(temp.root, "events.log")
        val private = listOf("测试名称", "content://tree", "/private/db", "SQLException", "金额")
        private.forEach { file.appendText(expected.replace("OPEN", it)) }
        file.appendText("${expected.trim()} SELECT * WHERE id=123\n")
        val output = ByteArrayOutputStream()
        val diagnostics = LocalDiagnostics(log, backgroundScope) { output }
        assertEquals(0, output.size())
        assertEquals(AppResult.Success(Unit), diagnostics.export("chosen"))
        assertEquals(expected, output.toString())
        assertEquals(expected, file.readText())
    }

    @Test
    fun prunesByAgeAndTotalBytesOldestFirst() {
        record()
        time += 7L * 24 * 60 * 60 * 1000
        assertTrue(log.snapshot().isNotBlank())
        time++
        assertEquals("", log.snapshot())
        val file = File(temp.root, "events.log")
        // 升级前的合法日志同样按时间与总量轮转。
        val old = "$time 0.2.0 35 1 BACKUP_IO COPY SYNC\n"
        time++
        file.writeText(old + "$time 1.0.0 35 1 BACKUP_IO COPY SYNC\n".repeat(60_000))
        record()
        assertTrue(file.length() in 1_999_900L..2_000_000L)
        val text = log.snapshot()
        assertFalse(text.contains(old))
        assertTrue(text.endsWith("LEDGER OPEN\n"))
    }

    @Test
    fun unwritableDirectoryDoesNotEscapeToCaller() {
        val file = temp.newFile()
        val broken = DiagnosticLog({ file }, { "1.0.0" }, 35) { time }
        broken.record(DiagnosticModule.WORKER, DiagnosticEvent.SYNC, AppError.NO_SPACE)
        assertEquals(0L, file.length())
    }
}
