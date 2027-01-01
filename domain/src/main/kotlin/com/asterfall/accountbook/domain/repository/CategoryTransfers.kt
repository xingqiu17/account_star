package com.asterfall.accountbook.domain.repository

import com.asterfall.accountbook.domain.model.Category
import com.asterfall.accountbook.domain.model.TransactionType
import com.asterfall.accountbook.domain.result.AppError
import com.asterfall.accountbook.domain.result.AppResult
import com.asterfall.accountbook.domain.rule.CategoryRules
import com.asterfall.accountbook.domain.rule.SystemCategories
import kotlinx.coroutines.flow.Flow

data class CategoryUsage(val count: Int, val mapped: Boolean)

data class NameGroup(
    val categoryId: Long,
    val name: String,
    val normalizedName: String,
    val count: Int,
    val fen: Long
)

data class NameTransfer(
    val source: Category,
    val targetId: Long,
    val normalizedName: String,
    val allCategories: Boolean,
    val expected: List<NameGroup>
)

interface CategoryTransfers {
    fun nameGroups(handle: LedgerHandle, type: TransactionType): Flow<List<NameGroup>>
    suspend fun transfer(handle: LedgerHandle, request: NameTransfer): AppResult<Unit>
    suspend fun removeCategory(
        handle: LedgerHandle,
        source: Category,
        expectedCount: Int,
        targetId: Long?
    ): AppResult<Unit>
}

fun Category.acceptsTransferFrom(source: Category) =
    id != source.id && CategoryRules.canSelect(this, source.type) &&
        !SystemCategories.isSystemHidden(this)

fun Category.removalError(enabledCount: Int, mapped: Boolean): AppError? = when {
    isPreset || SystemCategories.isSystemHidden(this) -> AppError.INVALID_CATEGORY
    isEnabled && !CategoryRules.mayDisable(enabledCount) -> AppError.LAST_ENABLED_CATEGORY
    mapped -> AppError.CATEGORY_MAPPED
    else -> null
}
