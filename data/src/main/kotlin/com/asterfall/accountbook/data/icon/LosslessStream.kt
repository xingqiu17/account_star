package com.asterfall.accountbook.data.icon

import java.nio.ByteBuffer

private const val PREDICTOR = 0
private const val COLOR = 1
private const val SUBTRACT_GREEN = 2
private const val PALETTE = 3
private const val MAX_CACHE_BITS = 11
private const val CHANNEL = 256
private const val LENGTH_CODES = 24
private const val DISTANCE_CODES = 40
private const val MAX_CODE_LENGTH = 15
private const val REPEAT_PREVIOUS = 16
private const val SHORT_ZERO = 17
private const val LONG_ZERO = 18
private val codeOrder = intArrayOf(17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)

// VP8L 按低位在前读取。检查变换、缓存和首个熵编码图像的五棵前缀树；像素由系统解码器复核。
@Suppress("MagicNumber")
internal class LosslessStream(private val input: ByteBuffer) {
    private var buffer = 0L
    private var available = 0

    private fun bits(count: Int): Int {
        while (available < count) {
            require(input.hasRemaining())
            buffer = buffer or ((input.get().toLong() and 255L) shl available)
            available += Byte.SIZE_BITS
        }
        val value = (buffer and ((1L shl count) - 1L)).toInt()
        buffer = buffer ushr count
        available -= count
        return value
    }

    fun checkStructure() {
        val transforms = mutableSetOf<Int>()
        while (bits(1) == 1) {
            val transform = bits(2)
            require(transforms.add(transform))
            when (transform) {
                SUBTRACT_GREEN -> continue
                PREDICTOR, COLOR -> bits(3)
                PALETTE -> bits(8)
            }
            // 变换附带的子图像不允许嵌套变换或元前缀码。
            return imageHeader(nested = true)
        }
        imageHeader(nested = false)
    }

    private fun imageHeader(nested: Boolean) {
        val cache = if (bits(1) == 1) {
            val size = bits(4)
            require(size in 1..MAX_CACHE_BITS)
            1 shl size
        } else {
            0
        }
        if (!nested && bits(1) == 1) {
            bits(3)
            return imageHeader(nested = true)
        }
        val green = CHANNEL + LENGTH_CODES + cache
        val alphabets = intArrayOf(green, CHANNEL, CHANNEL, CHANNEL, DISTANCE_CODES)
        val symbols = alphabets.map { alphabet -> prefixCode(alphabet) }
        if (nested || symbols.any { it == null }) {
            require(input.hasRemaining() || available > 0)
        } else if (symbols.first()!! < CHANNEL && symbols.all { it != null }) {
            require(!input.hasRemaining() && buffer == 0L)
        }
    }

    private fun prefixCode(alphabet: Int): Int? {
        if (bits(1) == 1) return simpleCode(alphabet)
        val lengths = IntArray(codeOrder.size)
        repeat(bits(4) + 4) { lengths[codeOrder[it]] = bits(3) }
        val code = PrefixLengths(lengths, allowEmpty = false)
        var remaining = if (bits(1) == 0) alphabet else 2 + bits(2 + 2 * bits(3))
        require(remaining <= alphabet)
        val tree = IntArray(alphabet)
        var index = 0
        var previous = 8
        while (index < alphabet && remaining-- > 0) {
            val symbol = code.single ?: code.read { bits(1) }
            val run = when (symbol) {
                REPEAT_PREVIOUS -> 3 + bits(2)
                SHORT_ZERO -> 3 + bits(3)
                LONG_ZERO -> 11 + bits(7)
                else -> 1
            }
            require(index + run <= alphabet)
            if (symbol in 1..MAX_CODE_LENGTH) previous = symbol
            if (symbol in 1..REPEAT_PREVIOUS) tree.fill(previous, index, index + run)
            index += run
        }
        return PrefixLengths(tree, allowEmpty = true).single
    }

    private fun simpleCode(alphabet: Int): Int? {
        val pair = bits(1) == 1
        val first = bits(if (bits(1) == 0) 1 else 8)
        require(first < alphabet)
        if (!pair) return first
        val second = bits(8)
        require(second < alphabet && first != second)
        return null
    }
}

private class PrefixLengths(lengths: IntArray, allowEmpty: Boolean) {
    private val counts = IntArray(MAX_CODE_LENGTH + 1)
    private val symbols = lengths.indices.filter { lengths[it] != 0 }.sortedBy { lengths[it] }
    val single: Int? = when {
        symbols.isEmpty() && allowEmpty -> 0
        symbols.size == 1 -> symbols[0]
        else -> null
    }

    init {
        if (symbols.isEmpty()) {
            require(allowEmpty)
        } else {
            for (symbol in symbols) counts[lengths[symbol]]++
            var slots = 1
            for (length in 1..MAX_CODE_LENGTH) {
                slots = slots * 2 - counts[length]
                require(slots >= 0)
            }
            require(single != null || slots == 0)
        }
    }

    fun read(bit: () -> Int): Int {
        var index = 0
        var value = 0
        for (length in 1..MAX_CODE_LENGTH) {
            value = value * 2 + bit()
            if (value < counts[length]) return symbols[index + value]
            value -= counts[length]
            index += counts[length]
        }
        throw IllegalArgumentException("无效的 VP8L 前缀码")
    }
}
