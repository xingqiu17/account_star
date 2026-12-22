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

    suspend fun read(name: String, token: String): FrozenSheet {
        bounded(source.length() <= MAX_ARCHIVE)
        val context = currentCoroutineContext()
        val xlsx = source.length() >= Int.SIZE_BYTES && DataInputStream(source.inputStream()).use {
            it.readInt() == ZIP_SIGNATURE
        }
        val stage = if (xlsx) {
            parse(context, null)
        } else {
            try {
                parse(context, Charsets.UTF_8)
            } catch (_: CharacterCodingException) {
                // 重开输出文件和解析器，丢弃此前写入的行、统计和异常样本。
                parse(context, Charset.forName("GB18030"))
            }
        }
        return stage.freeze(target, name, token, snapshot)
    }

    private fun parse(context: CoroutineContext, charset: Charset?): SpreadsheetStage =
        DataOutputStream(target.outputStream().buffered()).use { output ->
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
