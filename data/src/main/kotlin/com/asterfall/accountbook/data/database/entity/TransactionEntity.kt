package com.asterfall.accountbook.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Index.Order.ASC
import androidx.room.Index.Order.DESC
import androidx.room.PrimaryKey

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(
            name = "idx_transactions_date_order",
            value = ["transaction_date", "created_at", "id"],
            orders = [DESC, DESC, DESC]
        ),
        Index(
            name = "idx_transactions_category_date",
            value = ["category_id", "transaction_date"]
        ),
        Index(
            name = "idx_transactions_category_name_date",
            value = ["category_id", "normalized_name", "transaction_date"],
            orders = [ASC, ASC, DESC]
        )
    ]
)
internal data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val name: String,
    @ColumnInfo(name = "normalized_name") val normalizedName: String,
    @ColumnInfo(name = "amount_fen") val amountFen: Long,
    @ColumnInfo(name = "transaction_date") val transactionDate: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
