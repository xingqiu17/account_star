package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val MANIFEST = "manifest.json"
internal const val CATEGORIES = "categories.json"
internal const val TRANSACTIONS = "transactions.json"
internal const val MAX_ARCHIVE = 128L * 1024 * 1024
internal const val MAX_CATEGORIES = 50_000
internal const val MAX_ROWS = 500_000
private const val HEX = "0123456789abcdef"
private const val NIBBLE = 4
private const val MASK = 15

internal class BackupLimit : IOException()

internal fun bounded(condition: Boolean) {
    if (!condition) throw BackupLimit()
}

internal interface BookSource {
    fun categories(accept: (CategoryEntity) -> Unit)
    fun transactions(accept: (TransactionEntity) -> Unit)
}

internal fun MessageDigest.hex() = buildString {
    for (byte in digest()) {
        append(HEX[byte.toInt() shr NIBBLE and MASK])
        append(HEX[byte.toInt() and MASK])
    }
}

internal fun InputStream.freeze(file: File): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    file.outputStream().use { output ->
        var size = read(buffer)
        while (size >= 0) {
            total += size
            bounded(total <= MAX_ARCHIVE)
            hash.update(buffer, 0, size)
            output.write(buffer, 0, size)
            size = read(buffer)
        }
    }
    return hash.hex()
}

internal fun File.sha256(): String {
    val hash = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var size = input.read(buffer)
        while (size >= 0) {
            hash.update(buffer, 0, size)
            size = input.read(buffer)
        }
    }
    return hash.hex()
}

internal fun writeArchive(file: File, source: BookSource, info: BackupInfo) {
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
        val categories = zip.array(CATEGORIES) { emit ->
            source.categories { row ->
                emit(
                    """{"id":${row.id},"type":"${row.type}","name":${row.name.quoted()},""" +
                        """"iconKey":${row.iconKey.quoted()},"isPreset":${row.isPreset},""" +
                        """"isEnabled":${row.isEnabled}}"""
                )
            }
        }
        val transactions = zip.array(TRANSACTIONS) { emit ->
            source.transactions { row ->
                emit(
                    """{"id":${row.id},"categoryId":${row.categoryId},""" +
                        """"name":${row.name.quoted()},"amountFen":${row.amountFen},""" +
                        """"transactionDate":"${row.transactionDate}",""" +
                        """"createdAt":${row.createdAt},"updatedAt":${row.updatedAt}}"""
                )
            }
        }
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(info.manifest(categories, transactions).toByteArray())
        zip.closeEntry()
    }
    bounded(file.length() <= MAX_ARCHIVE)
}

private fun ZipOutputStream.array(name: String, rows: ((String) -> Unit) -> Unit): String {
    putNextEntry(ZipEntry(name))
    val digest = MessageDigest.getInstance("SHA-256")
    val writer = OutputStreamWriter(DigestOutputStream(this, digest), Charsets.UTF_8).buffered()
    writer.write("[")
    var first = true
    rows { json ->
        if (!first) writer.write(",")
        first = false
        writer.write(json)
    }
    writer.write("]")
    writer.flush()
    closeEntry()
    return digest.hex()
}

private fun BackupInfo.manifest(categories: String, transactions: String) = """
    {"format":"accountbook","formatVersion":1,"exportedAt":"$exportedAt",
    "sourceRevision":$sourceRevision,"incomeCount":${counts.income},
    "expenseCount":${counts.expense},"categoryCount":${counts.categories},
    "checksums":{"$CATEGORIES":"$categories","$TRANSACTIONS":"$transactions"}}
""".trimIndent()

internal fun Fields.info(): BackupInfo {
    require(keys == MANIFEST_FIELDS && get("format") == "accountbook" && get("formatVersion") == 1L)
    val timestamp = field<String>("exportedAt")
    require(timestamp.endsWith('Z'))
    val counts = BookCounts(field("incomeCount"), field("expenseCount"), field("categoryCount"))
    val revision = field<Long>("sourceRevision")
    require(revision >= 0 && counts.income >= 0 && counts.expense >= 0 && counts.categories >= 0)
    bounded(counts.categories <= MAX_CATEGORIES && counts.expense <= MAX_ROWS - counts.income)
    return BackupInfo(Instant.parse(timestamp), revision, counts)
}

private val MANIFEST_FIELDS = setOf(
    "format",
    "formatVersion",
    "exportedAt",
    "sourceRevision",
    "checksums",
    "incomeCount",
    "expenseCount",
    "categoryCount"
)
