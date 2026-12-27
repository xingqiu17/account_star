package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CaptureMappingEntity
import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.database.entity.TransactionEntity
import com.asterfall.accountbook.data.database.requireIconPair
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.domain.model.CaptureMappingDraft
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.Money
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BookCounts
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CaptureMappingRules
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
private const val MIN_ENTRIES = 3
internal const val MAX_TRANSACTIONS_BYTES = 180 * MIB
private val limits = mapOf(
    MANIFEST to 16384L,
    CATEGORIES to 16 * MIB,
    TRANSACTIONS to MAX_TRANSACTIONS_BYTES,
    MAPPINGS to 192 * MIB,
    CUSTOM_ICONS to MIB
)
private val mappingKeys = setOf("id", "type", "sourceName", "targetName", "targetCategoryId")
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
    fun customIcon(row: CustomIconEntity) = Unit
    fun category(row: CategoryEntity)
    fun transaction(row: TransactionEntity)
    fun mapping(row: CaptureMappingEntity)
}

private fun ZipFile.checkedNames(): Set<String> {
    require(size() in MIN_ENTRIES..(limits.size + CategoryIconKeys.MAX_CUSTOM_ICONS))
    val names = mutableSetOf<String>()
    var total = 0L
    for (entry in entries()) {
        require(names.add(entry.name))
        val limit = limits[entry.name] ?: CategoryIconKeys.MAX_CUSTOM_ICON_BYTES.toLong()
        bounded(entry.size in 0L..limit)
        total += entry.size
        bounded(total <= MAX_ARCHIVE_UNCOMPRESSED)
    }
    require(MANIFEST in names)
    return names
}

internal fun readArchive(
    file: File,
    today: LocalDate,
    sink: BookSink? = null,
    webp: WebpIconValidator = WebpIconValidator()
): BackupInfo {
    bounded(file.length() <= MAX_ARCHIVE)
    return ZipFile(file).use { zip ->
        val names = zip.checkedNames()
        val manifest = zip.parse(MANIFEST, null) { it.fields(manifest = true) }
        val info = manifest.info()
        val hashes = manifest.field<Fields>("checksums")
        val version = manifest.field<Long>("formatVersion")
        val expected = mutableSetOf(MANIFEST, CATEGORIES, TRANSACTIONS)
        if (version >= MAPPING_VERSION) expected.add(MAPPINGS)
        if (version == FORMAT_VERSION) expected.add(CUSTOM_ICONS)
        require(hashes.keys == expected - MANIFEST)
        val icons = if (CUSTOM_ICONS in expected) {
            zip.iconIndex(hashes.field(CUSTOM_ICONS))
        } else {
            emptyMap()
        }
        require(names == expected + icons.keys && icons.size.toLong() == info.counts.customIcons)
        for (meta in icons.values) {
            val icon = zip.readIcon(meta, webp)
            sink?.customIcon(icon)
        }
        val keys = icons.values.mapTo(mutableSetOf()) { it.iconKey }
        val validator = RecordValidator(today, sink, version, keys)
        zip.parse(CATEGORIES, hashes.field<String>(CATEGORIES)) { it.array(validator::category) }
        validator.finishCategories()
        zip.parse(TRANSACTIONS, hashes.field<String>(TRANSACTIONS)) {
            it.array(validator::transaction)
        }
        if (MAPPINGS in expected) {
            zip.parse(MAPPINGS, hashes.field<String>(MAPPINGS)) { it.array(validator::mapping) }
        }
        require(validator.counts() == info.counts)
        info
    }
}

internal fun <T> ZipFile.parse(name: String, expected: String?, parse: (BackupJson) -> T): T =
    checked(name, expected) { stream ->
        val json = BackupJson(InputStreamReader(stream, Charsets.UTF_8.newDecoder()).buffered())
        parse(json).also { json.finish() }
    }

internal fun <T> ZipFile.checked(name: String, expected: String?, read: (InputStream) -> T): T {
    val entry = requireNotNull(getEntry(name))
    val digest = MessageDigest.getInstance("SHA-256")
    val raw = SizedInput(getInputStream(entry), entry.size)
    val checked = CheckedInputStream(raw, CRC32())
    return DigestInputStream(checked, digest).use {
        val value = read(it)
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
    version: Long,
    private val icons: Set<String>
) {
    private val legacy = version == 1L
    private val withIcons = version == FORMAT_VERSION
    private val fields = when {
        legacy -> categoryKeys

        withIcons -> categoryKeys + setOf(
            "sortOrder",
            "originalIconKey",
            "iconDisplayMode",
            "originalIconDisplayMode"
        )

        else -> categoryKeys + "sortOrder"
    }
    private val legacyRows = mutableListOf<CategoryEntity>()
    private val categories = mutableMapOf<Long, TransactionType>()
    private val names = mutableSetOf<Pair<TransactionType, String>>()
    private val enabled = mutableSetOf<TransactionType>()
    private val hidden = mutableSetOf<Long>()
    private val mappingIds = mutableSetOf<Long>()
    private val sources = mutableSetOf<Pair<TransactionType, String>>()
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
            hidden.add(id)
        } else {
            require(normalized != SystemCategories.UNDEFINED_NORMALIZED)
            if (active) enabled.add(type)
        }
        val original = if (withIcons) values.field<String>("originalIconKey") else icon
        val mode = values.mode("iconDisplayMode")
        val originalMode = values.mode("originalIconDisplayMode")
        icons.requireIconPair(icon, original, mode, originalMode)
        if (sink != null) {
            val row = CategoryEntity(
                id, type, name, normalized, icon, preset, active, order.toInt(),
                original, mode, originalMode
            )
            if (legacy) legacyRows.add(row) else sink.category(row)
        }
    }

    private fun Fields.mode(name: String) =
        if (withIcons) IconDisplayMode.valueOf(field(name)) else IconDisplayMode.FOLLOW_THEME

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

    fun mapping(values: Fields) {
        bounded(mappingIds.size < MAX_ROWS)
        require(values.keys == mappingKeys)
        val id = values.field<Long>("id")
        require(id in 1..MAX_RECORD_ID && mappingIds.add(id))
        val type = TransactionType.valueOf(values.field("type"))
        val source = values.field<String>("sourceName")
        val target = values.nullableField<String>("targetName")
        val category = values.nullableField<Long>("targetCategoryId")
        val draft = CaptureMappingDraft(id, type, source, target, category)
        val result = CaptureMappingRules.validate(draft)
        require(result is AppResult.Success)
        val normalized = result.data.normalizedSourceName
        require(sources.add(type to normalized))
        // 停用后仍保留映射；系统隐藏类别不能作为显式目标。
        if (category != null) require(category !in hidden && categories[category] == type)
        sink?.mapping(
            CaptureMappingEntity(id, type, source, normalized, result.data.targetName, category)
        )
    }

    fun counts(): BookCounts {
        require(enabled.containsAll(TransactionType.entries))
        return BookCounts(
            income,
            ids.size - income,
            categories.size.toLong(),
            mappingIds.size.toLong(),
            icons.size.toLong()
        )
    }
}
