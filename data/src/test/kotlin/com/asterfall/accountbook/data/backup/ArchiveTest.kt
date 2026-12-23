package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val day = LocalDate.of(2026, 12, 19)
    private val info = BackupInfo(Instant.EPOCH, Long.MAX_VALUE, BookCounts(0, 1, 3))
    private val input = object : BookSource {
        override fun categories(accept: (CategoryEntity) -> Unit) {
            val expense = CategoryEntity(3, TransactionType.EXPENSE, "餐饮", "餐饮", "meal", true, true)
            accept(expense.copy(sortOrder = 9))
            accept(expense.copy(id = 1, name = "停用", isEnabled = false))
            accept(expense.copy(id = 2, type = TransactionType.INCOME))
        }

        override fun transactions(accept: (TransactionEntity) -> Unit) {
            accept(TransactionEntity(1, 1, " A\\\"🍜 ", "", 123, day.toString(), 0, Long.MAX_VALUE))
        }
    }

    private fun entries(): Map<String, String> {
        val file = temp.newFile()
        writeArchive(file, input, info)
        return ZipFile(file).use { zip ->
            zip.entries().asSequence().associate { entry ->
                entry.name to zip.getInputStream(entry).bufferedReader().use { it.readText() }
            }
        }
    }

    private fun zip(entries: Map<String, String>): File {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").apply {
        update(text.toByteArray())
    }.hex()

    @Test
    fun v2PreservesOrderAndV1RanksByPresetThenIdNotFilePosition() {
        val good = entries()
        val rows = good.getValue(CATEGORIES)
        val manifest = good.getValue(MANIFEST)
        fun orders(version: Int, categories: String): Map<Long, Int> {
            val header = manifest.replace("formatVersion\":2", "formatVersion\":$version")
                .replace(hash(rows), hash(categories))
            val file = zip(good + mapOf(MANIFEST to header, CATEGORIES to categories))
            val result = mutableMapOf<Long, Int>()
            readArchive(
                file,
                day,
                object : BookSink {
                    override fun category(row: CategoryEntity) {
                        result[row.id] = row.sortOrder
                    }
                    override fun transaction(row: TransactionEntity) = Unit
                }
            )
            return result
        }
        val legacy = rows.replace(Regex(",\"sortOrder\":[0-9]+"), "")
        assertEquals(9, orders(2, rows)[3L])
        assertEquals(mapOf(1L to 0, 2L to 0, 3L to 1), orders(1, legacy))
        assertThrows(IllegalArgumentException::class.java) { orders(1, rows) }
        assertThrows(IllegalArgumentException::class.java) { orders(2, legacy) }
        val invalid = rows.replace("sortOrder\":9", "sortOrder\":-1")
        assertThrows(IllegalArgumentException::class.java) { orders(2, invalid) }
    }

    @Test
    fun preservesRawNamesLargeIntegersAndDisabledReferences() {
        val file = zip(entries().toSortedMap())
        val sink = object : BookSink {
            override fun category(row: CategoryEntity) = Unit
            override fun transaction(row: TransactionEntity) {
                assertEquals(" A\\\"🍜 ", row.name)
                assertEquals("a\\\"🍜", row.normalizedName)
                assertEquals(Long.MAX_VALUE, row.updatedAt)
            }
        }
        assertEquals(info, readArchive(file, day, sink))
    }

    @Test
    fun undefinedMustBeDisabledPresetWithReservedName() {
        val good = entries()
        val original = good.getValue(CATEGORIES)
        val hidden = original.replace("停用\",\"iconKey\":\"meal", "未定义\",\"iconKey\":\"undefined")
        fun archive(rows: String): File {
            val manifest = good.getValue(MANIFEST).replace(hash(original), hash(rows))
            return zip(good + (MANIFEST to manifest) + (CATEGORIES to rows))
        }
        assertEquals(info, readArchive(archive(hidden), day))
        for (bad in listOf(
            hidden.replace("\"isEnabled\":false", "\"isEnabled\":true"),
            hidden.replace("\"isPreset\":true", "\"isPreset\":false"),
            hidden.replace("未定义", "伪造"),
            original.replace("停用", "未定义").replace("\"isEnabled\":false", "\"isEnabled\":true")
        )) {
            assertThrows(IllegalArgumentException::class.java) { readArchive(archive(bad), day) }
        }
    }

    @Test
    fun rejectsCorruptDigestPathsExtraFilesAndOversizedManifest() {
        val good = entries()
        val changed = good + (TRANSACTIONS to good.getValue(TRANSACTIONS) + " ")
        val path = good - CATEGORIES + ("../categories.json" to good.getValue(CATEGORIES))
        for (bad in listOf(changed, path, good + ("extra" to ""))) {
            assertThrows(IllegalArgumentException::class.java) { readArchive(zip(bad), day) }
        }
        val bomb = good + (MANIFEST to " ".repeat(100_000))
        assertThrows(BackupLimit::class.java) { readArchive(zip(bomb), day) }
    }

    @Test
    fun rejectsWrongTypesDuplicateFieldsDatesAndForeignKeysEvenWithCorrectHash() {
        val good = entries()
        val rows = good.getValue(TRANSACTIONS)
        val invalid = listOf(
            rows.replace("123", "123.0"),
            rows.replace("123", "1e3"),
            rows.replace("123", "\"123\""),
            rows.replace("123", "0"),
            rows.replace("123", "0123"),
            rows.replace("\"categoryId\":1", "\"categoryId\":5"),
            rows.replace("{", "{\"id\":1,"),
            rows.replace(day.toString(), day.plusDays(1).toString()),
            rows.dropLast(1) + "," + rows.drop(1),
            rows + "{}"
        )
        for (bad in invalid) {
            val manifest = good.getValue(MANIFEST).replace(hash(rows), hash(bad))
            val file = zip(good + (MANIFEST to manifest) + (TRANSACTIONS to bad))
            assertThrows(Exception::class.java) { readArchive(file, day) }
        }
    }

    @Test
    fun invalidCategoriesCannotPassByUpdatingChecksum() {
        val good = entries()
        val categories = good.getValue(CATEGORIES)
        val invalid = listOf(
            categories.replace("停用", " 餐饮 "),
            categories.replace("meal", "unknown"),
            categories.replace("INCOME", "EXPENSES"),
            categories.replace("\"id\":2", "\"id\":1"),
            categories.replace("\"isEnabled\":true", "\"isEnabled\":false")
        )
        for (bad in invalid) {
            val manifest = good.getValue(MANIFEST).replace(hash(categories), hash(bad))
            val file = zip(good + (MANIFEST to manifest) + (CATEGORIES to bad))
            assertThrows(IllegalArgumentException::class.java) { readArchive(file, day) }
        }
    }

    private fun withPrimaryKey(entry: String, value: Long): File {
        val good = entries()
        val id = if (entry == CATEGORIES) 3 else 1
        val rows = good.getValue(entry)
        val changed = rows.replace("\"id\":$id", "\"id\":$value")
        val manifest = good.getValue(MANIFEST).replace(hash(rows), hash(changed))
        return zip(good + (MANIFEST to manifest) + (entry to changed))
    }

    @Test
    fun bothPrimaryKeysUseTheSameInclusiveRecordLimit() {
        assertEquals(Long.MAX_VALUE - 1, MAX_RECORD_ID)
        val invalid = listOf(-1L, 0L, Long.MAX_VALUE)
        for (entry in listOf(CATEGORIES, TRANSACTIONS)) {
            assertEquals(info, readArchive(withPrimaryKey(entry, MAX_RECORD_ID), day))
            for (value in invalid) {
                val file = withPrimaryKey(entry, value)
                assertThrows(IllegalArgumentException::class.java) { readArchive(file, day) }
            }
        }
    }

    @Test
    fun boundaryArchiveWithGapInsertsCanBeExportedAndImportedAgain() {
        val categories = mutableListOf<CategoryEntity>()
        val rows = mutableListOf<TransactionEntity>()
        val book = object : BookSource, BookSink {
            override fun categories(accept: (CategoryEntity) -> Unit) = categories.forEach(accept)
            override fun transactions(accept: (TransactionEntity) -> Unit) = rows.forEach(accept)
            override fun category(row: CategoryEntity) {
                categories.add(row)
            }
            override fun transaction(row: TransactionEntity) {
                rows.add(row)
            }
        }
        input.categories { categories.add(if (it.id == 1L) it.copy(id = MAX_RECORD_ID) else it) }
        input.transactions { rows.add(it.copy(id = MAX_RECORD_ID, categoryId = MAX_RECORD_ID)) }
        fun roundTrip(metadata: BackupInfo) {
            val file = temp.newFile()
            writeArchive(file, book, metadata)
            categories.clear()
            rows.clear()
            assertEquals(metadata, readArchive(file, day, book))
        }
        roundTrip(info)
        for (id in 1L..10L) {
            val category = if (id == 1L) id else id + 2
            categories.add(categories.first().copy(id = category, name = "测试$id"))
            rows.add(rows.first().copy(id = id, categoryId = category))
        }
        roundTrip(info.copy(counts = BookCounts(0, 11, 13)))
        assertEquals(MAX_RECORD_ID, rows.single { it.id == MAX_RECORD_ID }.categoryId)
        assertEquals(11, rows.map { it.id }.toSet().size)
    }

    @Test
    fun streamsMoreThanOneHundredThousandRecords() {
        val large = object : BookSource by input {
            override fun transactions(accept: (TransactionEntity) -> Unit) {
                input.transactions { row -> repeat(100_001) { accept(row.copy(id = it + 1L)) } }
            }
        }
        val metadata = info.copy(counts = info.counts.copy(expense = 100_001))
        val file = temp.newFile()
        writeArchive(file, large, metadata)
        assertEquals(metadata, readArchive(file, day))
    }

    @Test
    fun rejectsWrongCountsVersionAndFormat() {
        val good = entries()
        val manifest = good.getValue(MANIFEST)
        val invalid = listOf(
            manifest.replace("expenseCount\":1", "expenseCount\":2"),
            manifest.replace("formatVersion\":2", "formatVersion\":3"),
            manifest.replace("accountbook", "unknown"),
            manifest.replaceFirst("{", "{\"formatVersion\":1,")
        )
        invalid.forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                readArchive(zip(good + (MANIFEST to bad)), day)
            }
        }
    }
}
