package com.asterfall.accountbook.domain.model

data class Category(
    val id: Long,
    val type: TransactionType,
    val name: String,
    val iconKey: String,
    val isPreset: Boolean,
    val isEnabled: Boolean,
    val sortOrder: Int = 0,
    val originalIconKey: String = iconKey,
    val iconDisplayMode: IconDisplayMode = IconDisplayMode.FOLLOW_THEME,
    val originalIconDisplayMode: IconDisplayMode = iconDisplayMode
) {
    init {
        require(iconDisplayMode == CategoryIconKeys.normalizedMode(iconKey, iconDisplayMode))
        require(
            originalIconDisplayMode ==
                CategoryIconKeys.normalizedMode(originalIconKey, originalIconDisplayMode)
        )
    }
}
