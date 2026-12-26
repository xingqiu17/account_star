package com.asterfall.accountbook.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asterfall.accountbook.domain.model.CaptureMapping
import com.asterfall.accountbook.domain.model.TransactionType

@Entity(
    tableName = "capture_mappings",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["target_category_id"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(
            name = "uq_capture_mappings_type_source",
            value = ["type", "normalized_source_name"],
            unique = true
        ),
        Index(name = "idx_capture_mappings_category", value = ["target_category_id"])
    ]
)
internal data class CaptureMappingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val type: TransactionType,
    @ColumnInfo(name = "source_name") val sourceName: String,
    @ColumnInfo(name = "normalized_source_name") val normalizedSourceName: String,
    @ColumnInfo(name = "target_name") val targetName: String?,
    @ColumnInfo(name = "target_category_id") val targetCategoryId: Long?
) {
    fun toDomain() =
        CaptureMapping(id, type, sourceName, normalizedSourceName, targetName, targetCategoryId)
}
