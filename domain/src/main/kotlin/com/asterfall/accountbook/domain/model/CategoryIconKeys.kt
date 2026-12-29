package com.asterfall.accountbook.domain.model

object CategoryIconKeys {
    val selectable = setOf(
        "meal", "game", "phone", "sport", "housing", "social", "car", "shopping", "fruit",
        "study", "gift", "home", "travel", "medical", "essentials", "snacks", "clothing",
        "vegetables", "child", "tobacco_alcohol", "pet", "transit", "entertainment", "books",
        "beauty", "elders", "digital", "gift_out", "office", "repair", "donation", "lottery",
        "family", "parcel", "salary", "part_time", "investment", "gift_in", "other_income"
    )
    val system = setOf("undefined")
    const val FALLBACK_ICON_KEY = "fallback"
    val all = selectable + system + setOf(FALLBACK_ICON_KEY)

    fun isFallbackKey(key: String) = key == FALLBACK_ICON_KEY

    const val CUSTOM_PREFIX = "custom:"
    const val MAX_CUSTOM_ICONS = 300
    const val MAX_CUSTOM_ICON_BYTES = 320 * 1024
    const val MAX_CUSTOM_ICONS_TOTAL_BYTES = 96L * 1024 * 1024
    private const val KEY_LENGTH = 32
    private val shaPattern = Regex("[0-9a-f]{64}")
    private val customPattern = Regex("$CUSTOM_PREFIX[0-9a-f]{$KEY_LENGTH}")

    fun customKeyFromSha256(sha256: String): String {
        require(shaPattern.matches(sha256))
        return CUSTOM_PREFIX + sha256.take(KEY_LENGTH)
    }

    fun isCustomKey(key: String) = customPattern.matches(key)

    fun isSelectableOrCustom(key: String) = key in selectable || isCustomKey(key)

    fun normalizedMode(key: String, mode: IconDisplayMode) =
        if (isCustomKey(key)) mode else IconDisplayMode.FOLLOW_THEME
}
