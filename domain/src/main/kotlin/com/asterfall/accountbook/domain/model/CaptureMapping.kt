package com.asterfall.accountbook.domain.model

data class CaptureMapping(
    val id: Long,
    val type: TransactionType,
    val sourceName: String,
    val normalizedSourceName: String,
    val targetName: String?,
    val targetCategoryId: Long?
)

data class CaptureMappingDraft(
    val id: Long? = null,
    val type: TransactionType,
    val sourceName: String,
    val targetName: String? = null,
    val targetCategoryId: Long? = null
)

@ConsistentCopyVisibility
data class ValidatedCaptureMapping internal constructor(
    val id: Long?,
    val type: TransactionType,
    val sourceName: String,
    val normalizedSourceName: String,
    val targetName: String?,
    val targetCategoryId: Long?
)

data class ResolvedCaptureTarget(val name: String, val categoryId: Long)
