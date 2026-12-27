package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.rule.LedgerCalendar
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val ZIP_SIGNATURE = 0x504b0304

internal class SpreadsheetReader(
    private val source: File,
    private val target: File,
    private val snapshot: SheetSnapshot,
    calendar: LedgerCalendar
) {
    private val today: LocalDate = calendar.today()
    private val now = calendar.nowMillis()

    suspend fun read(
        name: String,
        token: String,
        matches: suspend (String, String) -> SheetMatches = { _, _ -> SheetMatches() }
    ): FrozenSheet {
        bounded(source.length() <= MAX_SPREADSHEET)
        val context = currentCoroutineContext()
        val raw = File.createTempFile("rows", null, target.parentFile)
        try {
            val stage = decode(context, raw)
            val existing = if (stage.count == 0L) {
                SheetMatches()
            } else {
                matches(stage.minDate, stage.maxDate)
            }
            existing.stage(raw, target, stage, context)
            return stage.freeze(target, name, token, snapshot)
        } finally {
            raw.delete()
        }
    }

    private fun decode(context: CoroutineContext, raw: File): SpreadsheetStage {
        val xlsx = source.length() >= Int.SIZE_BYTES && DataInputStream(source.inputStream()).use {
            it.readInt() == ZIP_SIGNATURE
        }
        return if (xlsx) {
            parse(context, raw, null)
        } else {
            try {
                parse(context, raw, Charsets.UTF_8)
            } catch (_: CharacterCodingException) {
                // 重开输出文件和解析器，丢弃此前写入的行、统计和异常样本。
                parse(context, raw, Charset.forName("GB18030"))
            }
        }
    }

    private fun parse(context: CoroutineContext, raw: File, charset: Charset?): SpreadsheetStage =
        DataOutputStream(raw.outputStream().buffered()).use { output ->
            val stage = SpreadsheetStage(output, now)
            val parser = SpreadsheetParser(today, snapshot.categories, stage)
            val accept: SheetRow = { number, cells, date1904 ->
                context.ensureActive()
                parser.row(number, cells, date1904)
            }
            if (charset == null) source.readXlsx(accept) else source.readCsv(charset, accept)
            parser.finish()
            stage
        }
}
