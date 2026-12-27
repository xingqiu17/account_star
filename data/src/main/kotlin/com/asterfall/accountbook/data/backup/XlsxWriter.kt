package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.rule.AmountRules
import java.io.File
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val BASE = "http://schemas.openxmlformats.org"
private const val MAIN = "$BASE/spreadsheetml/2006/main"
private const val REL = "$BASE/officeDocument/2006/relationships"
private const val PACKAGE = "$BASE/package/2006/relationships"
private const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml"
private val headers = listOf("交易日期", "收支类型", "类别", "名称", "金额（元）")
private val parts = mapOf(
    "[Content_Types].xml" to """
        <Types xmlns="$BASE/package/2006/content-types">
        <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        <Default Extension="xml" ContentType="application/xml"/>
        <Override PartName="/xl/workbook.xml" ContentType="$MIME.sheet.main+xml"/>
        <Override PartName="/xl/styles.xml" ContentType="$MIME.styles+xml"/>
        <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$MIME.worksheet+xml"/>
        </Types>""",
    "_rels/.rels" to """
        <Relationships xmlns="$PACKAGE">
        <Relationship Id="rId1" Type="$REL/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>""",
    "xl/workbook.xml" to """
        <workbook xmlns="$MAIN" xmlns:r="$REL">
        <sheets><sheet name="账本明细" sheetId="1" r:id="rId1"/></sheets></workbook>""",
    "xl/_rels/workbook.xml.rels" to """
        <Relationships xmlns="$PACKAGE">
        <Relationship Id="rId1" Type="$REL/worksheet" Target="worksheets/sheet1.xml"/>
        <Relationship Id="rId2" Type="$REL/styles" Target="styles.xml"/>
        </Relationships>""",
    "xl/styles.xml" to """
        <styleSheet xmlns="$MAIN"><fonts count="1"><font/></fonts>
        <fills count="2"><fill><patternFill patternType="none"/></fill>
        <fill><patternFill patternType="gray125"/></fill></fills>
        <borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs>
        <cellXfs count="1"><xf xfId="0"/></cellXfs>
        <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""
)

private fun Writer.inlineText(value: String) {
    val escaped = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
    val space = if (value.trim() == value) "" else " xml:space=\"preserve\""
    write("<c t=\"inlineStr\"><is><t$space>$escaped</t></is></c>")
}

internal class XlsxWriter(private val output: Writer) {
    private var rows = 0L

    fun row(date: String, type: TransactionType, category: String, name: String, amountFen: Long) {
        output.write("<row>")
        output.inlineText(date)
        output.inlineText(if (type == TransactionType.INCOME) "收入" else "支出")
        output.inlineText(category)
        output.inlineText(name)
        output.write("<c><v>${AmountRules.editText(Money(amountFen))}</v></c></row>")
        rows++
    }

    companion object {
        fun write(file: File, emit: (XlsxWriter) -> Unit): Long {
            val rows = ZipOutputStream(file.outputStream().buffered()).use { zip ->
                for ((name, content) in parts) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.trimIndent().toByteArray())
                    zip.closeEntry()
                }
                val sheet = ZipEntry("xl/worksheets/sheet1.xml")
                zip.putNextEntry(sheet)
                val xml = zip.bufferedWriter()
                xml.write("<worksheet xmlns=\"$MAIN\"><sheetData><row>")
                headers.forEach(xml::inlineText)
                xml.write("</row>")
                val writer = XlsxWriter(xml)
                emit(writer)
                xml.write("</sheetData></worksheet>")
                xml.flush()
                zip.closeEntry()
                bounded(sheet.size <= MAX_TRANSACTIONS_BYTES)
                writer.rows
            }
            bounded(file.length() <= MAX_SPREADSHEET)
            return rows
        }
    }
}
