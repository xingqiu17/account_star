package com.asterfall.accountbook.data.icon

import com.asterfall.accountbook.data.backup.hex
import com.asterfall.accountbook.data.database.entity.CustomIconEntity
import com.asterfall.accountbook.domain.model.CategoryIconKeys
import com.asterfall.accountbook.domain.model.IconDisplayMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

internal fun iconRow(bytes: ByteArray): CustomIconEntity {
    val hash = MessageDigest.getInstance("SHA-256").apply { update(bytes) }.hex()
    return CustomIconEntity(
        CategoryIconKeys.customKeyFromSha256(hash),
        hash,
        IconDisplayMode.ORIGINAL_COLOR,
        bytes,
        123L
    )
}

// 每个通道使用单符号树，整图为一种颜色。无第三方编码器或测试资源依赖。
internal fun solid(index: Int): ByteArray {
    val bits = buildString {
        append("000")
        for (value in listOf(index and 255, index ushr 8, 7, 255)) {
            append("101")
            append(value.toString(2).padStart(8, '0').reversed())
        }
        append("1000")
    }
    return webp(32, bits)
}

// 构造可解码且恰为 320 KiB 的 VP8L：四通道使用 1..10,10 的完整前缀树，
// 略缩短前几个符号以容纳文件头。末尾像素的等长叶子用于区分 300 份样本。
private val fullImage by lazy {
    val size = CategoryIconKeys.MAX_CUSTOM_ICON_BYTES
    val bits = buildString {
        append("000")
        for (count in listOf(280, 256, 256, 256)) {
            append("01111")
            append("000000001001001001001001000" + "001".repeat(10) + "0")
            repeat(count) { i ->
                val length = if (i <= 10) minOf(10, i + 1) else 0
                append(length.toString(2).padStart(4, '0'))
            }
        }
        append("1000")
        val savings = 256 * 256 * 40 - ((size - 25) * 8 - length)
        append("0".repeat(savings / 9))
        append("1".repeat(9 - savings % 9))
        append('0')
    }
    webp(size, bits, fill = -1)
}

internal fun fullIcon(index: Int): ByteArray = fullImage.copyOf().apply {
    val bit = size * 8 - 1 - index * 10
    this[bit / 8] = (this[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
}

private fun webp(size: Int, bits: String, fill: Byte = 0): ByteArray {
    val bytes = ByteArray(size) { fill }
    val output = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    output.put("RIFF".toByteArray()).putInt(size - 8).put("WEBPVP8L".toByteArray())
    output.putInt(size - 20).put(0x2f).putInt(0x103fc0ff)
    bits.forEachIndexed { i, value ->
        val offset = 25 + i / 8
        val mask = 1 shl (i % 8)
        val current = bytes[offset].toInt()
        bytes[offset] = (if (value == '0') current and mask.inv() else current or mask).toByte()
    }
    return bytes
}
