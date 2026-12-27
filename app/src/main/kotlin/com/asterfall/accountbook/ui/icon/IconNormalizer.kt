@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 位移以画框边长为单位，预览与输出共用同一变换，缩放以手势中心为锚点。
internal data class IconCrop(val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun move(dx: Float, dy: Float, factor: Float, cx: Float, cy: Float): IconCrop {
        val next = (zoom * factor).coerceIn(0.25f, 8f)
        fun offset(old: Float, center: Float, delta: Float) =
            (center + (old - center) * next / zoom + delta).coerceIn(-next / 2, next / 2)
        return IconCrop(next, offset(x, cx, dx), offset(y, cy, dy))
    }

    fun scale(side: Float, width: Int, height: Int) = zoom * side / maxOf(width, height)
    fun left(side: Float, scaledWidth: Float) = (0.5f + x) * side - scaledWidth / 2
    fun top(side: Float, scaledHeight: Float) = (0.5f + y) * side - scaledHeight / 2
}

internal object IconNormalizer {
    private const val SIZE = 256

    private fun draw(source: Bitmap, crop: IconCrop): Bitmap {
        val result = createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val side = SIZE.toFloat()
        val scale = crop.scale(side, source.width, source.height)
        Canvas(result).apply {
            translate(crop.left(side, source.width * scale), crop.top(side, source.height * scale))
            scale(scale, scale)
            drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return result
    }

    suspend fun detect(source: Bitmap, crop: IconCrop) = withContext(Dispatchers.Default) {
        val image = draw(source, crop)
        try {
            mode(pixels(image))
        } finally {
            image.recycle()
        }
    }

    suspend fun normalize(source: Bitmap, crop: IconCrop) = withContext(Dispatchers.Default) {
        val image = draw(source, crop)
        try {
            val colors = pixels(image)
            require(colors.any { it ushr 24 > 16 })
            val output = ByteArrayOutputStream()
            require(image.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, output))
            require(output.size() in 1..CategoryIconKeys.MAX_CUSTOM_ICON_BYTES)
            output.toByteArray() to mode(colors)
        } finally {
            image.recycle()
        }
    }

    private fun pixels(bitmap: Bitmap) = IntArray(SIZE * SIZE).also {
        bitmap.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE)
    }

    internal fun mode(colors: IntArray): IconDisplayMode {
        var transparent = false
        var visible = false
        val min = intArrayOf(255, 255, 255)
        val max = IntArray(3)
        for (color in colors) {
            if (color ushr 24 <= 16) {
                transparent = true
                continue
            }
            visible = true
            for (i in 0..2) {
                val channel = color ushr (8 * i) and 255
                min[i] = minOf(min[i], channel)
                max[i] = maxOf(max[i], channel)
                if (max[i] - min[i] > 16) return IconDisplayMode.ORIGINAL_COLOR
            }
        }
        return if (transparent &&
            visible
        ) {
            IconDisplayMode.FOLLOW_THEME
        } else {
            IconDisplayMode.ORIGINAL_COLOR
        }
    }
}
