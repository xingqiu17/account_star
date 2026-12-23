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
import com.asterfall.accountbook.domain.rule.SystemCategories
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

internal const val MAX_RECORD_ID = Long.MAX_VALUE - 1

internal const val MIB = 1024L * 1024
internal const val MAX_TOTAL = 192 * MIB
internal const val MAX_TRANSACTIONS_BYTES = 180 * MIB
private val limits = mapOf(
    MANIFEST to 16384L,
    CATEGORIES to 16 * MIB,
    TRANSACTIONS to MAX_TRANSACTIONS_BYTES
)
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

internal fun readArchive(file: File, today: LocalDate, sink: BookSink? = null): BackupInfo {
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
        val validator = RecordValidator(today, sink, manifest["formatVersion"] == 1L)
        zip.parse(CATEGORIES, hashes.field<String>(CATEGORIES)) { it.array(validator::category) }
        validator.finishCategories()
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
    private val legacy: Boolean
) {
    private val fields = if (legacy) categoryKeys else categoryKeys + "sortOrder"
    private val legacyRows = mutableListOf<CategoryEntity>()
    private val categories = mutableMapOf<Long, TransactionType>()
    private val names = mutableSetOf<Pair<TransactionType, String>>()
    private val enabled = mutableSetOf<TransactionType>()
    private val ids = mutableSetOf<Long>()
    private var income = 0L

    fun category(values: Fields) {
        bounded(categories.size < MAX_CATEGORIES)
        require(values.keys == fields)
        val order = if (legacy) 0L else values.field<Long>("sortOrder")
        require(order in 0L..Int.MAX_VALUE.toLong())
        val id = values.field<Long>("id")
        val type = TransactionType.valueOf(values.field("type"))
        val name = values.field<String>("name")
        val icon = values.field<String>("iconKey")
        val active = values.field<Boolean>("isEnabled")
        val preset = values.field<Boolean>("isPreset")
        require(id in 1..MAX_RECORD_ID && categories.put(id, type) == null)
        require(NameRules.category(name) is AppResult.Success)
        val normalized = NameRules.normalize(name)
        require(names.add(type to normalized))
        if (SystemCategories.isSystemHidden(icon)) {
            require(icon == SystemCategories.UNDEFINED_ICON_KEY && preset && !active)
            require(normalized == SystemCategories.UNDEFINED_NORMALIZED)
        } else {
            require(normalized != SystemCategories.UNDEFINED_NORMALIZED)
            require(icon in CategoryIconKeys.selectable)
            if (active) enabled.add(type)
        }
        if (sink != null) {
            val row =
                CategoryEntity(id, type, name, normalized, icon, preset, active, order.toInt())
            if (legacy) legacyRows.add(row) else sink.category(row)
        }
    }

    fun finishCategories() {
        val comparator = compareByDescending<CategoryEntity> { it.isPreset }.thenBy { it.id }
        legacyRows.groupBy { it.type }.values.forEach { rows ->
            rows.sortedWith(comparator).forEachIndexed { order, row ->
                sink?.category(row.copy(sortOrder = order))
            }
        }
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
        require(id in 1..MAX_RECORD_ID && ids.add(id))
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
