package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.LedgerCalendar
import com.asterfall.accountbook.domain.rule.NameRules
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

// 外部输入预留续写空间；本机归档和恢复点还需容纳导入后新增的记录。
internal const val MAX_IMPORT_ID = Long.MAX_VALUE / 2
internal const val MAX_ARCHIVE_ID = Long.MAX_VALUE - 1_000_000_000L

private const val MIB = 1024L * 1024
private const val MAX_TOTAL = 192 * MIB
private val limits = mapOf(MANIFEST to 16384L, CATEGORIES to 16 * MIB, TRANSACTIONS to 180 * MIB)
private val categoryKeys = setOf("id", "type", "name", "iconKey", "isPreset", "isEnabled")
private val transactionKeys = setOf(
    "id",
    "categoryId",
    "name",
    "amountFen",
    "transactionDate",
    "createdAt",
    "updatedAt"
)

internal interface BookSink {
    fun category(row: CategoryEntity)
    fun transaction(row: TransactionEntity)
}

internal fun readArchive(
    file: File,
    today: LocalDate,
    sink: BookSink? = null,
    maxId: Long = MAX_IMPORT_ID
): BackupInfo {
    bounded(file.length() <= MAX_ARCHIVE)
    return ZipFile(file).use { zip ->
        require(zip.size() == limits.size)
        val entries = zip.entries().asSequence().toList()
        require(entries.map { it.name }.toSet() == limits.keys)
        entries.forEach { bounded(it.size in 0..limits.getValue(it.name)) }
        bounded(entries.sumOf { it.size } <= MAX_TOTAL)
        val manifest = zip.parse(MANIFEST, null) { it.fields(manifest = true) }
        val info = manifest.info()
        val hashes = manifest.field<Fields>("checksums")
        require(hashes.keys == setOf(CATEGORIES, TRANSACTIONS))
        val validator = RecordValidator(today, sink, maxId)
        zip.parse(CATEGORIES, hashes.field<String>(CATEGORIES)) { it.array(validator::category) }
        zip.parse(TRANSACTIONS, hashes.field<String>(TRANSACTIONS)) {
            it.array(validator::transaction)
        }
        require(validator.counts() == info.counts)
        info
    }
}

private fun <T> ZipFile.parse(name: String, expected: String?, parse: (BackupJson) -> T): T {
    val entry = requireNotNull(getEntry(name))
    val digest = MessageDigest.getInstance("SHA-256")
    val raw = SizedInput(getInputStream(entry), entry.size)
    val checked = CheckedInputStream(raw, CRC32())
    val stream = DigestInputStream(checked, digest)
    return InputStreamReader(stream, Charsets.UTF_8.newDecoder()).buffered().use {
        val json = BackupJson(it)
        val value = parse(json)
        json.finish()
        require(raw.remaining == 0L && checked.checksum.value == entry.crc)
        if (expected != null) require(expected == digest.hex())
        value
    }
}

private class SizedInput(input: InputStream, var remaining: Long) : FilterInputStream(input) {
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val size = super.read(buffer, offset, length)
        if (size > 0) remaining -= size
        bounded(remaining >= 0)
        return size
    }

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) remaining--
        bounded(remaining >= 0)
        return value
    }
}

private class RecordValidator(
    private val today: LocalDate,
    private val sink: BookSink?,
    private val maxId: Long
) {
    private val categories = mutableMapOf<Long, TransactionType>()
    private val names = mutableSetOf<Pair<TransactionType, String>>()
    private val enabled = mutableSetOf<TransactionType>()
    private val ids = mutableSetOf<Long>()
    private var income = 0L

    fun category(values: Fields) {
        bounded(categories.size < MAX_CATEGORIES)
        require(values.keys == categoryKeys)
        val id = values.field<Long>("id")
        val type = TransactionType.valueOf(values.field("type"))
        val name = values.field<String>("name")
        val icon = values.field<String>("iconKey")
        val active = values.field<Boolean>("isEnabled")
        val preset = values.field<Boolean>("isPreset")
        require(id in 1..maxId && categories.put(id, type) == null)
        require(icon in CategoryIconKeys.all && NameRules.category(name) is AppResult.Success)
        val normalized = NameRules.normalize(name)
        require(names.add(type to normalized))
        if (active) enabled.add(type)
        sink?.category(CategoryEntity(id, type, name, normalized, icon, preset, active))
    }

    fun transaction(values: Fields) {
        bounded(ids.size < MAX_ROWS)
        require(values.keys == transactionKeys)
        val id = values.field<Long>("id")
        val category = values.field<Long>("categoryId")
        val name = values.field<String>("name")
        val amount = values.field<Long>("amountFen")
        val date = values.field<String>("transactionDate")
        val created = values.field<Long>("createdAt")
        val updated = values.field<Long>("updatedAt")
        require(id in 1..maxId && ids.add(id))
        require(amount in 1..Money.MAX_FEN && NameRules.entry(name) is AppResult.Success)
        val day = LocalDate.parse(date)
        require(day.toString() == date && day in LedgerCalendar.FIRST_DATE..today)
        if (categories.getValue(category) == TransactionType.INCOME) income++
        sink?.transaction(
            TransactionEntity(
                id,
                category,
                name,
                NameRules.normalize(name),
                amount,
                date,
                created,
                updated
            )
        )
    }

    fun counts(): BookCounts {
        require(enabled.containsAll(TransactionType.entries))
        return BookCounts(income, ids.size - income, categories.size.toLong())
    }
}
