package com.asterfall.accountbook.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.model.TransactionType

@Entity(
    tableName = "categories",
    indices = [
        Index(
            name = "uq_categories_type_name",
            value = ["type", "normalized_name"],
            unique = true
        )
    ]
)
internal data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val type: TransactionType,
    val name: String,
    @ColumnInfo(name = "normalized_name") val normalizedName: String,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "is_preset") val isPreset: Boolean,
    @ColumnInfo(name = "is_enabled") val isEnabled: Boolean,
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
    @ColumnInfo(name = "original_icon_key", defaultValue = "''")
    val originalIconKey: String = iconKey,
    @ColumnInfo(name = "icon_display_mode", defaultValue = "'FOLLOW_THEME'")
    val iconDisplayMode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME,
    @ColumnInfo(name = "original_icon_display_mode", defaultValue = "'FOLLOW_THEME'")
    val originalIconDisplayMode: IconDisplayMode = iconDisplayMode
)
