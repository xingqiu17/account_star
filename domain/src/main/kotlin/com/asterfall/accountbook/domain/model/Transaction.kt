package com.asterfall.accountbook.domain.model

import java.time.LocalDate

data class Transaction(
    val id: Long,
    val category: Category,
    val name: String,
    val amount: Money,
    val date: LocalDate,
    val createdAt: Long,
    val updatedAt: Long
)
