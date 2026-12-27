@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import com.asterfall.accountbook.domain.model.IconDisplayMode.FOLLOW_THEME
import com.asterfall.accountbook.domain.model.IconDisplayMode.ORIGINAL_COLOR
import org.junit.Assert.assertEquals
import org.junit.Test

class IconNormalizerTest {
    @Test
    fun themeNeedsTransparencyAndOneVisibleColor() {
        assertEquals(FOLLOW_THEME, IconNormalizer.mode(intArrayOf(0, -1, 0x7ff0ffff)))
        assertEquals(FOLLOW_THEME, IconNormalizer.mode(intArrayOf(0x1000ff00, -1)))
        assertEquals(ORIGINAL_COLOR, IconNormalizer.mode(intArrayOf(-1, -1)))
        assertEquals(ORIGINAL_COLOR, IconNormalizer.mode(intArrayOf(0, -1, 0x1100ff00)))
        assertEquals(ORIGINAL_COLOR, IconNormalizer.mode(intArrayOf(0)))
    }

    @Test
    fun fitCenterAndPinchPreserveAspectAndGestureAnchor() {
        val crop = IconCrop()
        val side = 256f
        val scale = crop.scale(side, 512, 128)
        assertEquals(0.5f, scale)
        assertEquals(0f, crop.left(side, 512 * scale))
        assertEquals(96f, crop.top(side, 128 * scale))
        val zoomed = crop.move(0f, 0.125f, 2f, 0.25f, 0f)
        assertEquals(IconCrop(2f, -0.25f, 0.125f), zoomed)
        assertEquals(8f, zoomed.move(0f, 0f, 20f, 0f, 0f).zoom)
    }
}
