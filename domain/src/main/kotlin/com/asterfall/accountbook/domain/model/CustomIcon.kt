package com.asterfall.accountbook.domain.model

enum class IconDisplayMode { FOLLOW_THEME, ORIGINAL_COLOR }

data class CustomIconMeta(
    val iconKey: String,
    val contentSha256: String,
    val defaultDisplayMode: IconDisplayMode,
    val createdAt: Long,
    val byteSize: Int
)

data class CustomIconEntry(val meta: CustomIconMeta, val inUse: Boolean)
