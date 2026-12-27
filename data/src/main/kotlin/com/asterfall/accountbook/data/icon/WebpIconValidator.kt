package com.asterfall.accountbook.data.icon

import android.graphics.BitmapFactory
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SIDE = 256
private const val RIFF = 0x46464952
private const val WEBP = 0x50424557
private const val VP8L = 0x4c385056
private const val SIGNATURE = 0x2f
private const val CONTAINER = 20
private const val RIFF_HEADER = 8
private const val LOSSLESS_HEADER = 5
private const val DIMENSION_BITS = 14
private const val DIMENSION_MASK = (1 shl DIMENSION_BITS) - 1
private const val VERSION_SHIFT = 29

internal class WebpIconValidator(private val decode: ((ByteArray) -> Boolean)? = null) {
    fun isValid(bytes: ByteArray): Boolean = try {
        val minimum = CONTAINER + LOSSLESS_HEADER + 1
        require(bytes.size in minimum..CategoryIconKeys.MAX_CUSTOM_ICON_BYTES)
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(input.int == RIFF && input.int == bytes.size - RIFF_HEADER)
        require(input.int == WEBP && input.int == VP8L)
        val size = input.int
        val pad = size and 1
        require(size > LOSSLESS_HEADER && size == input.remaining() - pad)
        require(pad == 0 || bytes.last() == 0.toByte())
        require(input.get().toInt() == SIGNATURE)
        val header = input.int
        require(header ushr VERSION_SHIFT == 0)
        require((header and DIMENSION_MASK) + 1 == SIDE)
        require((header ushr DIMENSION_BITS and DIMENSION_MASK) + 1 == SIDE)
        input.limit(bytes.size - pad)
        LosslessStream(input).checkStructure()
        decode?.invoke(bytes) ?: true
    } catch (_: IllegalArgumentException) {
        false
    }

    companion object {
        val android = WebpIconValidator { bytes ->
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bitmap == null) {
                false
            } else {
                try {
                    bitmap.width == SIDE && bitmap.height == SIDE
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }
}
