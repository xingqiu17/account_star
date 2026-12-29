package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.database.migratedLedger
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.data.icon.fullIcon
import com.asterfall.accountbook.data.icon.iconRow
import com.asterfall.accountbook.data.icon.solid
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupPreview
import com.asterfall.accountbook.domain.repository.BookCounts
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class IconBook(val images: List<CustomIconEntity> = List(3) { iconRow(solid(it)) }) :
    BookSource {
    val info = BackupInfo(Instant.EPOCH, 42L, BookCounts(0, 1, 2, 1, images.size.toLong()))
    var expense = CategoryEntity(
        1,
        TransactionType.EXPENSE,
        "甲",
        "甲",
        images.first().iconKey,
        false,
        false,
        19,
        images[1].iconKey,
        IconDisplayMode.FOLLOW_THEME,
        IconDisplayMode.ORIGINAL_COLOR
    )

    override fun customIcons(accept: (CustomIconEntity) -> Unit) = images.forEach(accept)
    override fun categories(accept: (CategoryEntity) -> Unit) {
        accept(expense.copy(isEnabled = true))
        accept(CategoryEntity(2, TransactionType.INCOME, "乙", "乙", "salary", true, true))
    }
    override fun transactions(accept: (TransactionEntity) -> Unit) {
        accept(TransactionEntity(8, 1, "测试", "测试", 789, "2026-01-01", 0, 1))
    }
    override fun mappings(accept: (CaptureMappingEntity) -> Unit) {
        accept(CaptureMappingEntity(4, TransactionType.EXPENSE, "A", "a", null, 1))
    }
}

class IconArchiveTest {
    @get:Rule
    val temp = TemporaryFolder()
    private val day = LocalDate.of(2026, 12, 19)
    private val book = IconBook()
    private fun archive(source: IconBook = book) = temp.newFile().apply {
        writeArchive(this, source, source.info)
    }

    @Test
    fun fullLibraryAtExactByteLimitAndLargeLedgerDoNotShareSpreadsheetBudget() {
        val source = object : BookSource by book {
            override fun customIcons(accept: (CustomIconEntity) -> Unit) {
                repeat(300) { accept(iconRow(fullIcon(it))) }
            }
            override fun categories(accept: (CategoryEntity) -> Unit) {
                book.categories { row ->
                    val key = iconRow(fullIcon(0)).iconKey
                    accept(row.copy(iconKey = key, originalIconKey = key))
                }
            }
            override fun transactions(accept: (TransactionEntity) -> Unit) {
                val name = "合".repeat(70)
                book.transactions { row ->
                    repeat(MAX_ROWS) { accept(row.copy(id = it + 1L, name = name)) }
                }
            }
        }
        val info = book.info.copy(counts = BookCounts(0, MAX_ROWS.toLong(), 2, 1, 300))
        val file = temp.newFile()
        writeArchive(file, source, info)
        assertEquals(160 * MIB, MAX_ARCHIVE)
        assertEquals(320 * MIB, MAX_ARCHIVE_UNCOMPRESSED)
        ZipFile(file).use { zip ->
            assertEquals(305, zip.size())
            assertTrue(zip.getEntry(MANIFEST).size <= 16 * 1024)
            val total = zip.entries().asSequence().sumOf { it.size }
            assertTrue(total in (192 * MIB + 1)..MAX_ARCHIVE_UNCOMPRESSED)
        }
        val binary = temp.newFile()
        val stage = ImportStage(binary, info)
        stage.prepare(file, day)
        assertTrue(binary.length() > 192 * MIB)
        migratedLedger { sql, db ->
            sql.autoCommit = false
            stage.load(db, Job())
            sql.commit()
            assertEquals(info.counts, db.counts())
        }
        RandomAccessFile(file, "rw").use { it.setLength(MAX_ARCHIVE + 1) }
        assertThrows(BackupLimit::class.java) { readArchive(file, day) }
    }

    @Test
    fun fallbackPairSurvivesV4RoundTrip() {
        book.expense = book.expense.copy(
            iconKey = "fallback",
            originalIconKey = "fallback",
            originalIconDisplayMode = IconDisplayMode.FOLLOW_THEME
        )
        snapshotInstallAndRecoveryIncludeUnusedOriginalAndCurrentIconBytes()
    }

    @Test
    fun snapshotInstallAndRecoveryIncludeUnusedOriginalAndCurrentIconBytes() =
        migratedLedger { sql, db ->
            val original = DatabaseSnapshot(db, EmptyCoroutineContext)
            val recovery = temp.newFile()
            val old = original.write(recovery, Instant.EPOCH)
            val file = archive()
            assertEquals(book.info, readArchive(file, day))
            val stage = ImportStage(temp.newFile(), book.info)
            stage.prepare(file, day)
            sql.autoCommit = false
            val preview = BackupPreview("token", book.info, "local", 7, old.counts)
            stage.install(db, preview, "recovery", Job())
            sql.commit()
            assertEquals(BookVersion("local", 8, "recovery"), db.versionInfo())
            val exported = temp.newFile()
            val info = original.write(exported, Instant.EPOCH)
            assertEquals(book.info.counts, info.counts)
            assertEquals(info, readArchive(exported, day))
            val restored = mutableListOf<CustomIconEntity>()
            original.customIcons { restored.add(it) }
            for (image in book.images) {
                val row = restored.single { it.iconKey == image.iconKey }
                assertEquals(image.meta(), row.meta())
                assertArrayEquals(image.imageBytes, row.imageBytes)
            }
            original.categories {
                if (it.id == 1L) assertEquals(book.expense.copy(isEnabled = true), it)
            }
            val undo = ImportStage(temp.newFile(), old)
            undo.prepare(recovery, day)
            val target = BackupPreview("undo", old, "local", 8, info.counts)
            undo.install(db, target, "next", Job())
            sql.commit()
            assertEquals(BookVersion("local", 9, "next"), db.versionInfo())
            assertEquals(old.counts, db.counts())
            original.transactions { assertEquals(123L, it.amountFen) }
        }

    @Test
    fun truncatedStageRollsBackAllTablesRevisionAndRecoveryPointer() = migratedLedger { sql, db ->
        val prior = iconRow(solid(42))
        sql.prepareStatement("INSERT INTO custom_icons VALUES(?,?,'ORIGINAL_COLOR',?,1)").use {
            it.setString(1, prior.iconKey)
            it.setString(2, prior.contentSha256)
            it.setBytes(3, prior.imageBytes)
            it.executeUpdate()
        }
        db.execSQL("UPDATE categories SET original_icon_key='${prior.iconKey}' WHERE id=3")
        val binary = temp.newFile()
        val stage = ImportStage(binary, book.info)
        stage.prepare(archive(), day)
        val before = db.counts()
        val preview = BackupPreview("token", book.info, "local", 7, before)
        RandomAccessFile(binary, "rw").use { it.setLength(it.length() - 1) }
        sql.autoCommit = false
        assertThrows(java.io.EOFException::class.java) { stage.install(db, preview, "next", Job()) }
        sql.rollback()
        assertEquals(before, db.counts())
        assertEquals(BookVersion("local", 7, "point"), db.versionInfo())
        val restored = DatabaseSnapshot(db, EmptyCoroutineContext)
        restored.customIcons { assertArrayEquals(prior.imageBytes, it.imageBytes) }
        restored.categories { if (it.id == 3L) assertEquals(prior.iconKey, it.originalIconKey) }
        assertEquals("point", RecoveryCommit().obsolete("previous", "point"))
    }

    @Test
    fun forgedButRehashedFilesAndDanglingReferencesFailBeforeInstallation() =
        migratedLedger { _, db ->
            val before = db.counts()
            fun reject(file: File) {
                assertThrows(IllegalArgumentException::class.java) { readArchive(file, day) }
                val stage = ImportStage(temp.newFile(), book.info)
                assertThrows(IllegalArgumentException::class.java) { stage.prepare(file, day) }
                assertEquals(before, db.counts())
                assertEquals(BookVersion("local", 7, "point"), db.versionInfo())
            }
            val original = book.expense
            val missing = iconRow(solid(99)).iconKey
            for (bad in listOf(
                original.copy(iconKey = missing),
                original.copy(originalIconKey = missing),
                original.copy(originalIconKey = "meal"),
                original.copy(iconKey = "meal", iconDisplayMode = IconDisplayMode.ORIGINAL_COLOR)
            )) {
                book.expense = bad
                reject(archive())
            }
            book.expense = original
            val fake = solid(8).apply { fill(0, 25) }
            val animation = solid(9).apply { "VP8X".toByteArray().copyInto(this, 12) }
            for (bad in listOf(fake, animation)) {
                reject(archive(IconBook(book.images.take(2) + iconRow(bad))))
            }
            val valid = archive()
            val decoder = WebpIconValidator { false }
            assertThrows(IllegalArgumentException::class.java) {
                readArchive(valid, day, webp = decoder)
            }
            assertThrows(IllegalArgumentException::class.java) {
                ImportStage(temp.newFile(), book.info).prepare(valid, day, decoder)
            }
        }

    @Test
    fun duplicateNamesAndBadCentralCrcAreRejectedEvenWhenDigestsMatch() {
        val file = archive()
        val entries = ZipFile(file).use { zip ->
            zip.entries().asSequence().map { it.name }.filter { it.startsWith("icons/") }.toList()
        }
        val content = file.readBytes().toString(Charsets.ISO_8859_1)
        val duplicate = content.replace(entries[1], entries[0])
        file.writeBytes(duplicate.toByteArray(Charsets.ISO_8859_1))
        assertThrows(Exception::class.java) { readArchive(file, day) }
        val centralHeader = content.lastIndexOf(entries.first()) - 46
        val crc = centralHeader + 16
        val bytes = content.toByteArray(Charsets.ISO_8859_1)
        bytes[crc] = (bytes[crc].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { readArchive(file, day) }
    }

    @Test
    fun exactEntrySetAndPerImageChecksumAreMandatory() {
        val good = ZipFile(archive()).use { zip ->
            zip.entries().asSequence().associate { entry ->
                entry.name to zip.getInputStream(entry).use { it.readBytes() }
            }
        }
        val icon = good.keys.first { it.startsWith("icons/") }
        val bytes = good.getValue(icon)
        val extra = "icons/${"f".repeat(32)}.webp"
        val invalid = listOf(
            good - icon,
            good - CUSTOM_ICONS,
            good + (extra to bytes),
            good - icon + ("../$icon" to bytes),
            good + (icon to solid(100)),
            good + (icon to (bytes + 0)),
            good + (icon to (fullIcon(1) + 0)),
            good + (CUSTOM_ICONS to "[]".toByteArray())
        )
        invalid.forEach { entries ->
            val file = temp.newFile()
            ZipOutputStream(file.outputStream()).use { zip ->
                entries.forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value)
                    zip.closeEntry()
                }
            }
            assertThrows(Exception::class.java) { readArchive(file, day) }
        }
    }
}
