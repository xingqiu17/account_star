package com.asterfall.accountbook.data.backup

import com.asterfall.accountbook.data.database.entity.CategoryEntity
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.data.icon.WebpIconValidator
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.CustomIconMeta
import com.asterfall.accountbook.domain.model.IconDisplayMode
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private val iconFields = setOf(
    "iconKey",
    "contentSha256",
    "defaultDisplayMode",
    "createdAt",
    "entryName",
    "byteSize"
)

internal fun CategoryEntity.categoryJson() =
    """{"id":$id,"type":"$type","name":${name.quoted()},""" +
        """"iconKey":${iconKey.quoted()},"isPreset":$isPreset,"isEnabled":$isEnabled,""" +
        """"sortOrder":$sortOrder,"originalIconKey":${originalIconKey.quoted()},""" +
        """"iconDisplayMode":"$iconDisplayMode","originalIconDisplayMode":"$originalIconDisplayMode"}"""

private val CustomIconMeta.entryName: String
    get() = "icons/${iconKey.removePrefix(CategoryIconKeys.CUSTOM_PREFIX)}.webp"

private fun CustomIconMeta.json() = """{"iconKey":"$iconKey","contentSha256":"$contentSha256",""" +
    """"defaultDisplayMode":"$defaultDisplayMode","createdAt":$createdAt,""" +
    """"entryName":"$entryName","byteSize":$byteSize}"""

internal fun ZipOutputStream.writeIcons(source: BookSource): String {
    // 只保留索引，图片逐张从快照写入，不聚合整库 BLOB。
    val icons = mutableListOf<CustomIconMeta>()
    source.customIcons { row ->
        val meta = row.meta()
        bounded(icons.size < CategoryIconKeys.MAX_CUSTOM_ICONS)
        bounded(meta.byteSize in 1..CategoryIconKeys.MAX_CUSTOM_ICON_BYTES)
        require(meta.iconKey == CategoryIconKeys.customKeyFromSha256(meta.contentSha256))
        putNextEntry(ZipEntry(meta.entryName))
        write(row.imageBytes)
        closeEntry()
        icons.add(meta)
    }
    return array(CUSTOM_ICONS) { emit -> icons.forEach { emit(it.json()) } }
}

internal fun ZipFile.iconIndex(hash: String): Map<String, CustomIconMeta> {
    val icons = mutableMapOf<String, CustomIconMeta>()
    var total = 0L
    parse(CUSTOM_ICONS, hash) { json ->
        json.array { fields ->
            bounded(icons.size < CategoryIconKeys.MAX_CUSTOM_ICONS)
            require(fields.keys == iconFields)
            val size = fields.field<Long>("byteSize")
            bounded(size in 1L..CategoryIconKeys.MAX_CUSTOM_ICON_BYTES.toLong())
            total += size
            bounded(total <= CategoryIconKeys.MAX_CUSTOM_ICONS_TOTAL_BYTES)
            val meta = CustomIconMeta(
                fields.field("iconKey"),
                fields.field("contentSha256"),
                IconDisplayMode.valueOf(fields.field("defaultDisplayMode")),
                fields.field("createdAt"),
                size.toInt()
            )
            require(meta.iconKey == CategoryIconKeys.customKeyFromSha256(meta.contentSha256))
            require(meta.entryName == fields.field<String>("entryName"))
            require(icons.put(meta.entryName, meta) == null)
        }
    }
    return icons
}

internal fun ZipFile.readIcon(
    meta: CustomIconMeta,
    validator: WebpIconValidator
): CustomIconEntity {
    require(getEntry(meta.entryName).size == meta.byteSize.toLong())
    val bytes = checked(meta.entryName, meta.contentSha256) { it.readBytes() }
    require(validator.isValid(bytes))
    return CustomIconEntity(
        meta.iconKey,
        meta.contentSha256,
        meta.defaultDisplayMode,
        bytes,
        meta.createdAt
    )
}
