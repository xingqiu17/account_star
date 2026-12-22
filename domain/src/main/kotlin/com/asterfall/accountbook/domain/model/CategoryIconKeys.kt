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
    val all = selectable + system
}
