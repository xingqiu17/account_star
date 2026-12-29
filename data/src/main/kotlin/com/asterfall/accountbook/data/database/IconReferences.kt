package com.asterfall.accountbook.data.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import com.asterfall.accountbook.domain.rule.SystemCategories

internal fun Set<String>.requireIconPair(
    key: String,
    original: String,
    mode: IconDisplayMode,
    originalMode: IconDisplayMode
) {
    require(mode == CategoryIconKeys.normalizedMode(key, mode))
    require(originalMode == CategoryIconKeys.normalizedMode(original, originalMode))
    if (SystemCategories.isSystemHidden(key)) {
        require(original == key)
    } else {
        fun valid(icon: String) = icon in CategoryIconKeys.selectable ||
            CategoryIconKeys.isFallbackKey(icon) || icon in this
        require(valid(key) && valid(original))
    }
}

internal fun SupportSQLiteDatabase.verifyIconReferences() {
    val library = mutableSetOf<String>()
    query("SELECT icon_key, content_sha256 FROM custom_icons").use { rows ->
        while (rows.moveToNext()) {
            check(library.size < CategoryIconKeys.MAX_CUSTOM_ICONS)
            val key = rows.getString(0)
            check(key == CategoryIconKeys.customKeyFromSha256(rows.getString(1)))
            library.add(key)
        }
    }
    val sql = """SELECT icon_key,original_icon_key,icon_display_mode,original_icon_display_mode
        FROM categories"""
    query(sql).use { rows ->
        val originalMode = rows.getColumnIndexOrThrow("original_icon_display_mode")
        while (rows.moveToNext()) {
            library.requireIconPair(
                rows.getString(0),
                rows.getString(1),
                IconDisplayMode.valueOf(rows.getString(2)),
                IconDisplayMode.valueOf(rows.getString(originalMode))
            )
        }
    }
}
