@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IconSourceDecoderTest {
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private fun chunk(tag: String, payload: ByteArray) = ByteBuffer.allocate(8 + payload.size)
        .order(
            ByteOrder.LITTLE_ENDIAN
        ).put(tag.toByteArray()).putInt(payload.size).put(payload).array()

    private fun webp(extra: ByteArray = byteArrayOf()) =
        chunk("RIFF", "WEBP".toByteArray() + extra + chunk("VP8L", byteArrayOf(47, 0)))

    @Test
    fun acceptsBitmapSignaturesAndRejectsAnimatedWebpGifAndBadContainers() {
        assertEquals("png", IconSourceDecoder.format(png))
        assertEquals("jpeg", IconSourceDecoder.format(byteArrayOf(-1, -40, -1)))
        assertEquals("webp", IconSourceDecoder.format(webp()))
        assertEquals("svg", IconSourceDecoder.format("\uFEFF <svg/>".toByteArray()))
        listOf(
            "GIF89a".toByteArray(),
            png.copyOf(6),
            byteArrayOf(-1, -40),
            webp().copyOf(13),
            webp(chunk("ANIM", ByteArray(6))),
            webp(chunk("ANMF", ByteArray(6))),
            webp(chunk("VP8X", ByteArray(10).apply { this[0] = 2 }))
        ).forEach { assertTrue(runCatching { IconSourceDecoder.format(it) }.isFailure) }
    }

    @Test
    fun limitsActualStreamLengthAndStopsAtFirstExcessByte() {
        val bytes = ByteArray(10_000_001)
        png.copyInto(bytes)
        assertEquals(10_000_000, IconSourceDecoder.read(bytes.inputStream(0, 10_000_000)).size)
        assertTrue(runCatching { IconSourceDecoder.read(bytes.inputStream()) }.isFailure)
        bytes[0] = '<'.code.toByte()
        val input = bytes.inputStream()
        assertTrue(runCatching { IconSourceDecoder.read(input) }.isFailure)
        assertEquals(9_000_000, input.available())
    }

    @Test
    fun readsBothTiffOrdersAndIgnoresTruncatedOrInvalidOffsets() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            for (value in 1..8) {
                val bytes = ByteBuffer.allocate(
                    36
                ).putShort((-40).toShort()).putShort((-31).toShort())
                    .putShort(32).put("Exif\u0000\u0000".toByteArray()).order(order)
                    .putShort(if (order == ByteOrder.LITTLE_ENDIAN) 0x4949 else 0x4d4d)
                    .putShort(42).putInt(8).putShort(1).putShort(0x112).putShort(3).putInt(1)
                    .putShort(value.toShort()).putShort(0).array()
                assertEquals(value, orientation(bytes))
                assertEquals(1, orientation(bytes.copyOf(35)))
                ByteBuffer.wrap(bytes).order(order).putInt(16, Int.MAX_VALUE)
                assertEquals(1, orientation(bytes))
            }
        }
    }
}
