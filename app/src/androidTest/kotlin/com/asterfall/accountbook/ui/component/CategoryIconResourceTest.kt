package com.asterfall.accountbook.ui.component

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import com.asterfall.accountbook.R
import com.asterfall.accountbook.data.database.PresetCategories
import com.asterfall.accountbook.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryIconResourceTest {
    @Test
    fun allIconsRenderWithContrastInBothThemes() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(app.resources.configuration)
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            val context = app.createConfigurationContext(config)
            val rendered = mutableSetOf<List<Int>>()
            for (preset in PresetCategories.all) {
                val key = preset.iconKey
                val id = requireNotNull(CategoryIconCatalog.drawable(key))
                assertEquals("ic_category_$key", context.resources.getResourceEntryName(id))
                val icon = requireNotNull(context.getDrawable(id))
                val bitmap = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                icon.setBounds(0, 0, 72, 72)
                icon.draw(Canvas(bitmap))
                val pixels = IntArray(72 * 72)
                bitmap.getPixels(pixels, 0, 72, 0, 0, 72, 72)
                val background = if (preset.type == TransactionType.EXPENSE) {
                    R.color.category_expense_background
                } else {
                    R.color.category_income_background
                }
                val ink = pixels.first { Color.alpha(it) == 255 }
                assertTrue(
                    key,
                    ColorUtils.calculateContrast(ink, context.getColor(background)) >= 3.0
                )
                assertTrue(key, rendered.add(pixels.toList()))
            }
            assertEquals(39, rendered.size)
        }
    }
}
