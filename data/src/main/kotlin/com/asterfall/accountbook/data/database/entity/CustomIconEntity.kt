package com.asterfall.accountbook.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asterfall.accountbook.domain.model.CustomIconMeta
import com.asterfall.accountbook.domain.model.IconDisplayMode

@Entity(
    tableName = "custom_icons",
    indices = [Index(name = "uq_custom_icons_sha256", value = ["content_sha256"], unique = true)]
)
internal class CustomIconEntity(
    @PrimaryKey @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "content_sha256") val contentSha256: String,
    @ColumnInfo(name = "default_display_mode") val defaultDisplayMode: IconDisplayMode,
    @ColumnInfo(name = "image_bytes") val imageBytes: ByteArray,
    @ColumnInfo(name = "created_at") val createdAt: Long
) {
    fun meta() =
        CustomIconMeta(iconKey, contentSha256, defaultDisplayMode, createdAt, imageBytes.size)
}
