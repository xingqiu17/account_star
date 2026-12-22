package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.domain.result.AppError
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class XlsxReaderTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val fixture = SheetFixture(temp)
    private val header = """<row r="5"><c r="C5" t="s"><v>0</v></c>
        <c r="D5" t="inlineStr"><is><t>金额</t></is></c>
        <c r="AA5" t="s"><v>1</v></c></row>"""
    private val data = """<row r="10"><c r="C10"><v>45292.75</v></c>
        <c r="D10"><f>1+1</f><v>2</v></c>
        <c r="AA10" t="inlineStr"><is><r><t>A</t></r><r><t>B</t></r></is></c></row>"""
    private val sst = """<sst><si><r><t>日</t></r><r><t>期</t></r></si><si><t>名称</t></si></sst>"""

    private fun workbook(rows: String, mode: Int = 0, strings: String = sst): File {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            fun part(path: String, xml: String) {
                zip.putNextEntry(ZipEntry("xl/$path"))
                zip.write(xml.trimIndent().toByteArray())
                zip.closeEntry()
            }
            part("worksheets/a.xml", "<worksheet><sheetData>$rows</sheetData></worksheet>")
            part("worksheets/b.xml", "<worksheet><sheetData><row/></sheetData></worksheet>")
            part("sharedStrings.xml", strings)
            part(
                "workbook.xml",
                """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <workbookPr date1904="$mode"/><sheets><sheet r:id="b"/><sheet r:id="a"/>
                    <sheet r:id="ignored"/></sheets></workbook>"""
            )
            part(
                "_rels/workbook.xml.rels",
                """<Relationships><Relationship Id="a" Target="/xl/worksheets/a.xml"/>
                    <Relationship Id="b" Target="worksheets/b.xml"/></Relationships>"""
            )
        }
        return file
    }

    @Test
    fun firstPopulatedSheetSparseReferencesFormulaCacheAndEpochs() {
        val first = fixture.parse(workbook(header + data)).entries().single()
        assertEquals("2024-01-01", first.date)
        assertEquals("AB", first.name)
        assertEquals(200L, first.amount)
        val alternate = fixture.parse(workbook(header + data.replace("45292", "43830"), 1))
        assertEquals(first, alternate.entries().single())
        val invalid = fixture.parse(workbook(header + data.replace("45292", "0")))
        assertEquals(10, invalid.preview.sampleIssues.single().rowNumber)
    }

    @Test
    fun rejectsWideRowsExpandedSharedStringsAndOutOfRangeReferences() {
        val strings = sst.replace("</sst>", "<si><t>${"x".repeat(CELL_LIMIT)}</t></si></sst>")
        for (cells in listOf(
            "<c><v>1</v></c>".repeat(257),
            "<c><v>${"x".repeat(CELL_LIMIT)}</v></c>".repeat(9),
            "<c t=\"s\"><v>2</v></c>".repeat(9),
            "<c r=\"XFE6\"><v>1</v></c>"
        )) {
            val file = workbook("$header<row>$cells</row>", strings = strings)
            val failure = assertThrows(BackupLimit::class.java) { fixture.parse(file) }
            assertEquals(AppError.BACKUP_LIMIT, failure.backupError())
        }
    }

    @Test
    fun unsafeXmlAndUnresolvedStringsAreRejected() {
        val unsafe = """<!DOCTYPE sst [<!ENTITY x SYSTEM "file:///missing">]>$sst"""
        assertThrows(IllegalArgumentException::class.java) {
            fixture.parse(workbook(header, strings = unsafe))
        }
        assertThrows(IndexOutOfBoundsException::class.java) {
            fixture.parse(workbook(header.replace("<v>1", "<v>2")))
        }
    }

    @Test
    fun rejectsExcessiveEntryCountAndOversizedSource() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            repeat(ENTRY_LIMIT + 1) { zip.putNextEntry(ZipEntry("$it")) }
        }
        assertThrows(BackupLimit::class.java) { fixture.parse(file) }
        RandomAccessFile(file, "rw").use { it.setLength(MAX_ARCHIVE + 1) }
        assertThrows(BackupLimit::class.java) { fixture.parse(file) }
    }

    @Test
    fun compressedSharedStringsCannotExceedMemoryBudget() {
        val item = "<si><t>${"A".repeat(CELL_LIMIT)}</t></si>"
        val file = workbook(header, strings = "<sst>${item.repeat(513)}</sst>")
        assertThrows(BackupLimit::class.java) { fixture.parse(file) }
    }

    @Test
    fun rejectsZipBombBeforeInflatingLargePart() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("xl/workbook.xml"))
            val block = ByteArray(MIB.toInt())
            repeat(181) { zip.write(block) }
        }
        assertThrows(BackupLimit::class.java) { fixture.parse(file) }
    }
}
