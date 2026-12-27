package com.asterfall.accountbook.data.icon

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebpIconValidatorTest {
    private fun chunk(tag: String, payload: ByteArray, badPad: Boolean = false): ByteArray {
        val pad = payload.size and 1
        val out = ByteBuffer.allocate(8 + payload.size + pad).order(ByteOrder.LITTLE_ENDIAN)
        out.put(tag.toByteArray()).putInt(payload.size).put(payload)
        if (pad == 1) out.put(if (badPad) 1 else 0)
        return out.array()
    }

    private fun vp8xPayload(flags: Int, width: Int = 256, height: Int = 256): ByteArray {
        val w = width - 1
        val h = height - 1
        return byteArrayOf(
            flags.toByte(), 0, 0, 0,
            (w and 0xff).toByte(), (w ushr 8 and 0xff).toByte(), (w ushr 16 and 0xff).toByte(),
            (h and 0xff).toByte(), (h ushr 8 and 0xff).toByte(), (h ushr 16 and 0xff).toByte()
        )
    }

    private fun riff(vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write("WEBP".toByteArray())
            chunks.forEach(::write)
        }.toByteArray()
        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(body.size).put(body).array()
    }

    private fun vp8lChunk(simpleWebp: ByteArray): ByteArray =
        simpleWebp.copyOfRange(12, simpleWebp.size)

    @Test
    fun requiresExactLosslessContainerAndRealDecoderApproval() {
        val valid = solid(1)
        val full = fullIcon(0)
        val sample = "5249464624000000574542505650384c170000002fffc03f00" +
            "0710fd8ffe070014e9ff7f8ae87fea7fff0100"
        val encoded = sample.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val validator = WebpIconValidator()
        assertEquals(CategoryIconKeys.MAX_CUSTOM_ICON_BYTES, full.size)
        for (image in listOf(valid, full, encoded)) assertTrue(validator.isValid(image))
        var decoded = 0
        val hook = WebpIconValidator {
            decoded++
            false
        }
        val malformed = listOf(
            valid + 0,
            valid.copyOf(25),
            valid.copyOf().apply { fill(0, 25) },
            valid.copyOf().apply { fill(-1, 25) },
            encoded.copyOf().apply { this[lastIndex] = 1 },
            full + 0
        ) + listOf(0, 4, 8, 12, 16, 20, 21, 23, 24).map { i ->
            valid.copyOf().apply { this[i] = -2 }
        } + listOf("VP8X", "ANIM", "ANMF", "VP8 ").map { tag ->
            valid.copyOf().apply { tag.toByteArray().copyInto(this, 12) }
        }
        malformed.forEach { assertFalse(hook.isValid(it)) }
        assertEquals(0, decoded)
        assertFalse(hook.isValid(valid))
        assertEquals(1, decoded)
    }

    @Test
    fun acceptsStaticExtendedVp8xWithOptionalIccpAndRejectsAnimatedOrInvalidChunks() {
        val validator = WebpIconValidator()
        val vp8l = vp8lChunk(solid(2))
        val iccpEven = chunk("ICCP", ByteArray(16) { 1 })
        val iccpOdd = chunk("ICCP", ByteArray(15) { 2 })
        val validExtended = listOf(
            riff(chunk("VP8X", vp8xPayload(0x10)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x20)), iccpEven, vp8l),
            riff(chunk("VP8X", vp8xPayload(0x30)), iccpOdd, vp8l),
            riff(chunk("VP8X", vp8xPayload(0x00)), vp8l)
        )
        validExtended.forEach { assertTrue(validator.isValid(it)) }

        var decoded = 0
        val hook = WebpIconValidator {
            decoded++
            true
        }
        val badPadIccp = chunk("ICCP", ByteArray(15), badPad = true)
        val rejected = listOf(
            riff(chunk("VP8X", vp8xPayload(0x02)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x08)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x04)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x40)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10, width = 255)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10, height = 128)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x20)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10)), iccpEven, vp8l),
            riff(chunk("VP8X", vp8xPayload(0x20)), vp8l, iccpEven),
            riff(chunk("VP8X", vp8xPayload(0x20)), iccpEven, iccpEven, vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10)), vp8l, vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10)), chunk("ANIM", ByteArray(6)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10)), chunk("ANMF", ByteArray(16)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x10)), chunk("VP8 ", ByteArray(16))),
            riff(chunk("VP8X", vp8xPayload(0x10)), chunk("EXIF", ByteArray(8)), vp8l),
            riff(chunk("VP8X", vp8xPayload(0x20)), badPadIccp, vp8l)
        )
        rejected.forEach { assertFalse(hook.isValid(it)) }
        assertEquals(0, decoded)
    }
}
