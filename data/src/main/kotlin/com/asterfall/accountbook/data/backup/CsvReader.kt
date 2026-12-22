package com.asterfall.accountbook.data.backup

import java.io.File
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

internal const val CELL_LIMIT = 32767
internal const val COLUMN_LIMIT = 16384
internal const val MAX_ROW_COLUMNS = 256
internal const val MAX_ROW_CHARS = 256 * 1024
internal typealias SheetRow = (Int, Map<Int, String>, Boolean) -> Unit

internal fun Charset.strictDecoder() = newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)

internal fun File.readCsv(charset: Charset, accept: SheetRow) {
    InputStreamReader(inputStream(), charset.strictDecoder()).buffered().use {
        CsvReader(accept).read(it)
    }
}

private enum class CsvState { START, TEXT, QUOTED, AFTER_QUOTE }

private class CsvReader(private val accept: SheetRow) {
    private val cells = mutableMapOf<Int, String>()
    private val field = StringBuilder()
    private var state = CsvState.START
    private var column = 0
    private var rowChars = 0
    private var number = 1
    private var afterCr = false

    fun read(input: Reader) {
        var value = input.read()
        if (value == '\uFEFF'.code) value = input.read()
        while (value >= 0) {
            val char = value.toChar()
            if (!afterCr || char != '\n') consume(char)
            afterCr = char == '\r' && state != CsvState.QUOTED
            value = input.read()
        }
        require(state != CsvState.QUOTED)
        if (column > 0 || state != CsvState.START) endRow()
    }

    private fun consume(char: Char) {
        when {
            char == '"' -> quote()

            state == CsvState.QUOTED -> field.append(char)

            char == ',' -> {
                bounded(column + 1 < MAX_ROW_COLUMNS)
                endField()
            }

            char == '\n' || char == '\r' -> endRow()

            else -> {
                require(state != CsvState.AFTER_QUOTE)
                field.append(char)
                state = CsvState.TEXT
            }
        }
        bounded(field.length <= CELL_LIMIT && rowChars + field.length <= MAX_ROW_CHARS)
    }

    private fun quote() {
        state = when (state) {
            CsvState.START -> CsvState.QUOTED

            CsvState.QUOTED -> CsvState.AFTER_QUOTE

            CsvState.AFTER_QUOTE -> {
                field.append('"')
                CsvState.QUOTED
            }

            CsvState.TEXT -> error("Invalid CSV quote")
        }
    }

    private fun endField() {
        rowChars += field.length
        if (field.isNotEmpty()) cells[column] = field.toString()
        column++
        field.clear()
        state = CsvState.START
    }

    private fun endRow() {
        endField()
        accept(number++, cells, false)
        cells.clear()
        column = 0
        rowChars = 0
    }
}
