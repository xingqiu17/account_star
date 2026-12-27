package com.asterfall.accountbook.data.icon

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebpIconValidatorAndroidTest {
    private fun encode(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP_LOSSLESS
    ): ByteArray {
        val out = ByteArrayOutputStream()
        assertTrue(bitmap.compress(format, 100, out))
        return out.toByteArray()
    }

    @Test
    fun acceptsRealAndroidLosslessWebpOutputsAndRejectsLossyOrWrongSize() {
        val solid = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF3B82F6"))
        }
        val monochrome = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
            Canvas(this).drawCircle(128f, 128f, 90f, paint)
        }
        val gradient = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    256f,
                    256f,
                    intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            Canvas(this).drawRoundRect(16f, 16f, 240f, 240f, 48f, 48f, paint)
        }
        val wrongSize = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        try {
            assertTrue(WebpIconValidator.android.isValid(encode(solid)))
            assertTrue(WebpIconValidator.android.isValid(encode(monochrome)))
            assertTrue(WebpIconValidator.android.isValid(encode(gradient)))
            assertFalse(
                WebpIconValidator.android.isValid(
                    encode(gradient, Bitmap.CompressFormat.WEBP_LOSSY)
                )
            )
            assertFalse(WebpIconValidator.android.isValid(encode(wrongSize)))
        } finally {
            listOf(solid, monochrome, gradient, wrongSize).forEach(Bitmap::recycle)
        }
    }
}
