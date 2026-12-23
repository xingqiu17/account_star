package com.asterfall.accountbook.domain.model

data class Category(
    val id: Long,
    val type: TransactionType,
    val name: String,
    val iconKey: String,
    val isPreset: Boolean,
    val isEnabled: Boolean,
    val sortOrder: Int = 0
)
