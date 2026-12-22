package com.asterfall.accountbook.data.backup

import java.io.File
import java.util.zip.ZipFile
import org.xml.sax.Attributes

private const val STRING_BUDGET = 32 * MIB
private const val STRING_OVERHEAD = 64
private const val LETTERS = 26
private const val EXCEL_ROWS = 1048576
private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

private class Workbook : SheetXml() {
    val ids = mutableListOf<String>()
    var date1904 = false

    override fun start(tag: String, attrs: Attributes) {
        when (tag) {
            "workbookPr" -> date1904 = attrs.getValue("date1904") in setOf("1", "true")

            "sheet" -> {
                bounded(ids.size < ENTRY_LIMIT)
                ids += requireNotNull(attrs.getValue(RELATIONS, "id") ?: attrs.getValue("r:id"))
            }
        }
    }
}

private class Relationships : SheetXml() {
    val paths = mutableMapOf<String, String>()
    override fun start(tag: String, attrs: Attributes) {
        if (tag == "Relationship" && attrs.getValue("TargetMode") != "External") {
            val target = requireNotNull(attrs.getValue("Target"))
            bounded(paths.size < ENTRY_LIMIT)
            val id = requireNotNull(attrs.getValue("Id"))
            paths[id] = if (target.startsWith('/')) target.drop(1) else "xl/$target"
        }
    }
}

private abstract class CellText : SheetXml() {
    protected val text = StringBuilder()
    protected var textLimit = CELL_LIMIT
    private var capture = false
    private var phonetic = false

    override fun start(tag: String, attrs: Attributes) {
        when (tag) {
            "rPh" -> phonetic = true
            "t", "v" -> capture = !phonetic
        }
    }

    override fun end(tag: String) {
        when (tag) {
            "rPh" -> phonetic = false
            "t", "v" -> capture = false
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (capture) {
            bounded(text.length + length <= textLimit)
            text.append(ch, start, length)
        }
    }
}

private class SharedStrings : CellText() {
    val values = mutableListOf<String>()
    private var budget = STRING_BUDGET
    override fun end(tag: String) {
        super.end(tag)
        if (tag == "si") {
            budget -= STRING_OVERHEAD + text.length * Char.SIZE_BYTES
            bounded(budget >= 0)
            values += text.toString()
            text.clear()
        }
    }
}

private fun columnIndex(reference: String): Int {
    var column = 0
    for (char in reference.takeWhile { it in 'A'..'Z' }) {
        column = column * LETTERS + (char - 'A') + 1
        bounded(column <= COLUMN_LIMIT)
    }
    require(column > 0)
    return column - 1
}

private class Worksheet(
    private val strings: List<String>,
    private val date1904: Boolean,
    private val accept: SheetRow
) : CellText() {
    private val cells = mutableMapOf<Int, String>()
    private var number = 0
    private var column = -1
    private var rowChars = 0
    private var shared = false
    var populated = false
        private set

    override fun start(tag: String, attrs: Attributes) {
        super.start(tag, attrs)
        when (tag) {
            "row" -> {
                number = attrs.getValue("r")?.toInt() ?: number + 1
                require(number in 1..EXCEL_ROWS)
                column = -1
                rowChars = 0
                cells.clear()
            }

            "c" -> {
                column = attrs.getValue("r")?.let(::columnIndex) ?: column + 1
                bounded(column < COLUMN_LIMIT)
                shared = attrs.getValue("t") == "s"
                textLimit = if (shared) CELL_LIMIT else minOf(CELL_LIMIT, MAX_ROW_CHARS - rowChars)
                text.clear()
            }
        }
    }

    override fun end(tag: String) {
        super.end(tag)
        when (tag) {
            "c" -> {
                val raw = text.toString()
                val value = if (shared) strings[raw.trim().toInt()] else raw
                if (value.isNotBlank()) {
                    rowChars += value.length
                    bounded(cells.size < MAX_ROW_COLUMNS && rowChars <= MAX_ROW_CHARS)
                    cells[column] = value
                }
            }

            "row" -> if (cells.isNotEmpty()) {
                populated = true
                accept(number, cells, date1904)
            }
        }
    }
}

internal fun File.readXlsx(accept: SheetRow) {
    ZipFile(this).use { zip ->
        val xml = XlsxXml(zip)
        val book = Workbook()
        val links = Relationships()
        val strings = SharedStrings()
        xml.parse("xl/workbook.xml", book)
        xml.parse("xl/_rels/workbook.xml.rels", links)
        val sst = "xl/sharedStrings.xml"
        if (zip.getEntry(sst) != null) xml.parse(sst, strings)
        for (id in book.ids) {
            val sheet = Worksheet(strings.values, book.date1904, accept)
            xml.parse(links.paths.getValue(id), sheet)
            if (sheet.populated) return
        }
        error("Empty workbook")
    }
}
