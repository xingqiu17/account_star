package com.asterfall.accountbook.data.icon

import com.asterfall.accountbook.domain.model.CategoryIconKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebpIconValidatorTest {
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
}
