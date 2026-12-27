package com.asterfall.accountbook.data.icon

import android.graphics.BitmapFactory
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val SIDE = 256
private const val RIFF = 0x46464952
private const val WEBP = 0x50424557
private const val VP8L = 0x4c385056
private const val VP8X = 0x58385056
private const val ICCP = 0x50434349
private const val SIGNATURE = 0x2f
private const val RIFF_HEADER = 8
private const val CHUNK_HEADER = 8
private const val CONTAINER = 12 + CHUNK_HEADER
private const val VP8X_SIZE = 10
private const val VP8X_RESERVED_BYTES = 3
private const val VP8X_ICCP = 0x20
private const val VP8X_ALPHA = 0x10
private const val VP8X_ALLOWED_FLAGS = VP8X_ICCP or VP8X_ALPHA
private const val MAX_ICCP_BYTES = 65_536
private const val BYTE_MASK = 0xff
private const val BYTE_SHIFT = 8
private const val WORD_SHIFT = 16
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
        require(input.int == WEBP)
        when (input.int) {
            VP8L -> checkSingleLossless(bytes, input)
            VP8X -> checkExtendedLossless(bytes, input)
            else -> throw IllegalArgumentException("不支持的 WebP 容器")
        }
        decode?.invoke(bytes) ?: true
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun checkSingleLossless(bytes: ByteArray, input: ByteBuffer) {
        val size = input.int
        val pad = size and 1
        require(size > LOSSLESS_HEADER && size == input.remaining() - pad)
        require(pad == 0 || bytes.last() == 0.toByte())
        input.limit(bytes.size - pad)
        checkLosslessPayload(input)
    }

    // Android API 31+ 的 Bitmap.compress(WEBP_LOSSLESS) 会为 sRGB 位图写入 VP8X + ICCP + VP8L。
    private fun checkExtendedLossless(bytes: ByteArray, input: ByteBuffer) {
        val expectIccp = checkVp8xHeader(input)
        var seenIccp = false
        var seenVp8l = false
        while (input.hasRemaining()) {
            require(input.remaining() >= CHUNK_HEADER)
            val tag = input.int
            val size = input.int
            val pad = size and 1
            require(size > 0 && size <= input.remaining() - pad)
            require(pad == 0 || bytes[input.position() + size] == 0.toByte())
            when (tag) {
                ICCP -> {
                    require(expectIccp && !seenIccp && !seenVp8l && size <= MAX_ICCP_BYTES)
                    seenIccp = true
                }

                VP8L -> {
                    require(!seenVp8l && size > LOSSLESS_HEADER)
                    val payload = input.slice().order(ByteOrder.LITTLE_ENDIAN)
                    payload.limit(size)
                    checkLosslessPayload(payload)
                    seenVp8l = true
                }

                else -> throw IllegalArgumentException("不允许的 WebP 分块")
            }
            input.position(input.position() + size + pad)
        }
        require(seenVp8l && seenIccp == expectIccp)
    }

    private fun checkVp8xHeader(input: ByteBuffer): Boolean {
        val vp8xSize = input.int
        require(vp8xSize == VP8X_SIZE && input.remaining() > VP8X_SIZE + CHUNK_HEADER)
        val flags = input.get().toInt() and BYTE_MASK
        require(flags and VP8X_ALLOWED_FLAGS.inv() == 0)
        repeat(VP8X_RESERVED_BYTES) { require(input.get() == 0.toByte()) }
        require(readUint24(input) + 1 == SIDE && readUint24(input) + 1 == SIDE)
        return flags and VP8X_ICCP != 0
    }

    private fun checkLosslessPayload(input: ByteBuffer) {
        require(input.get().toInt() == SIGNATURE)
        val header = input.int
        require(header ushr VERSION_SHIFT == 0)
        require((header and DIMENSION_MASK) + 1 == SIDE)
        require((header ushr DIMENSION_BITS and DIMENSION_MASK) + 1 == SIDE)
        LosslessStream(input).checkStructure()
    }

    private fun readUint24(input: ByteBuffer): Int {
        val b0 = input.get().toInt() and BYTE_MASK
        val b1 = input.get().toInt() and BYTE_MASK
        val b2 = input.get().toInt() and BYTE_MASK
        return b0 or (b1 shl BYTE_SHIFT) or (b2 shl WORD_SHIFT)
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
