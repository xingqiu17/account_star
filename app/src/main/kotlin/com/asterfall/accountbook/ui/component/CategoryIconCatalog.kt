package com.asterfall.accountbook.ui.component

import com.asterfall.accountbook.R
import com.asterfall.accountbook.domain.model.CategoryIconKeys

object CategoryIconCatalog {
    private val icons = mapOf(
        "meal" to R.drawable.ic_category_meal,
        "game" to R.drawable.ic_category_game,
        "phone" to R.drawable.ic_category_phone,
        "sport" to R.drawable.ic_category_sport,
        "housing" to R.drawable.ic_category_housing,
        "social" to R.drawable.ic_category_social,
        "car" to R.drawable.ic_category_car,
        "shopping" to R.drawable.ic_category_shopping,
        "fruit" to R.drawable.ic_category_fruit,
        "study" to R.drawable.ic_category_study,
        "gift" to R.drawable.ic_category_gift,
        "home" to R.drawable.ic_category_home,
        "travel" to R.drawable.ic_category_travel,
        "medical" to R.drawable.ic_category_medical,
        "essentials" to R.drawable.ic_category_essentials,
        "snacks" to R.drawable.ic_category_snacks,
        "clothing" to R.drawable.ic_category_clothing,
        "vegetables" to R.drawable.ic_category_vegetables,
        "child" to R.drawable.ic_category_child,
        "tobacco_alcohol" to R.drawable.ic_category_tobacco_alcohol,
        "pet" to R.drawable.ic_category_pet,
        "transit" to R.drawable.ic_category_transit,
        "entertainment" to R.drawable.ic_category_entertainment,
        "books" to R.drawable.ic_category_books,
        "beauty" to R.drawable.ic_category_beauty,
        "elders" to R.drawable.ic_category_elders,
        "digital" to R.drawable.ic_category_digital,
        "gift_out" to R.drawable.ic_category_gift_out,
        "office" to R.drawable.ic_category_office,
        "repair" to R.drawable.ic_category_repair,
        "donation" to R.drawable.ic_category_donation,
        "lottery" to R.drawable.ic_category_lottery,
        "family" to R.drawable.ic_category_family,
        "parcel" to R.drawable.ic_category_parcel,
        "salary" to R.drawable.ic_category_salary,
        "part_time" to R.drawable.ic_category_part_time,
        "investment" to R.drawable.ic_category_investment,
        "gift_in" to R.drawable.ic_category_gift_in,
        "other_income" to R.drawable.ic_category_other_income,
        CategoryIconKeys.FALLBACK_ICON_KEY to R.drawable.ic_category_undefined,
        "undefined" to R.drawable.ic_category_undefined
    )

    val keys: Set<String> = icons.keys.also { require(it == CategoryIconKeys.all) }

    fun drawable(key: String): Int? = icons[key]
}
