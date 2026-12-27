@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val decimal = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")

internal fun Float.coordinate() = also { require(abs(it) <= 100_000f) }

internal fun String.scalar(): Float {
    val text = trim().removeSuffix("px")
    require(text.length <= 64 && decimal.matches(text))
    return text.toFloat().coordinate()
}

private class Numbers(val text: String) {
    var index = 0
    fun peek(): Char? {
        while (index < text.length && text[index].isWhitespace()) index++
        return text.getOrNull(index)
    }

    fun read(flag: Boolean = false): Float {
        if (peek() == ',') index++
        val start = requireNotNull(peek())
        if (flag) {
            require(start == '0' || start == '1')
            index++
            return (start - '0').toFloat()
        }
        val match = requireNotNull(decimal.matchAt(text, index))
        require(match.range.last - index < 64)
        index = match.range.last + 1
        return match.value.toFloat().coordinate()
    }
}

internal fun String.numbers(max: Int): List<Float> {
    val source = Numbers(this)
    return buildList {
        while (source.peek() != null) {
            require(size < max)
            add(source.read())
        }
    }
}

// 先展开隐式命令和相对坐标，限制整份 SVG 的实际工作量，再交给 AndroidX 绘制弧线。
internal class SvgPaths {
    private var remaining = 4096

    fun points(value: String, close: Boolean): String {
        val points = value.numbers(remaining * 2)
        require(points.size >= 4 && points.size % 2 == 0)
        return parse("M${points.joinToString(" ")}${if (close) "Z" else ""}")
    }

    fun parse(value: String): String {
        val source = Numbers(value)
        val cursor = Cursor()
        var command = ' '
        require(source.peek()?.uppercaseChar() == 'M')
        return buildString {
            while (true) {
                val ch = source.peek() ?: break
                require(--remaining >= 0)
                if (ch.isLetter()) {
                    source.index++
                    command = ch
                }
                val op = command.uppercaseChar()
                val count = requireNotNull(arity[op])
                val args = FloatArray(count) { source.read(op == 'A' && it in 3..4) }
                cursor.advance(command, args)
                if (op == 'A' && (args[0] == 0f || args[1] == 0f)) {
                    append("L${args[5]} ${args[6]}")
                } else {
                    append(op)
                    args.joinTo(this, " ")
                }
                command = when (command) {
                    'M' -> 'L'
                    'm' -> 'l'
                    'Z', 'z' -> ' '
                    else -> command
                }
            }
        }
    }

    private class Cursor {
        private var x = 0f
        private var y = 0f
        private var startX = 0f
        private var startY = 0f

        fun advance(command: Char, args: FloatArray) {
            val op = command.uppercaseChar()
            if (op == 'A') {
                // 避免退化半径在弧线中心换算时放大成非有限坐标。
                require(args[0] == 0f || args[0] >= 0.0001f)
                require(args[1] == 0f || args[1] >= 0.0001f)
            }
            if (command.isLowerCase()) {
                val first = if (op == 'A') 5 else 0
                for (i in first until args.size) {
                    val delta = if (op == 'V' || (i - first) % 2 == 1) y else x
                    args[i] = (args[i] + delta).coordinate()
                }
            }
            when (op) {
                'H' -> x = args[0]

                'V' -> y = args[0]

                'Z' -> {
                    x = startX
                    y = startY
                }

                else -> {
                    x = args[args.size - 2]
                    y = args.last()
                    if (op == 'M') {
                        startX = x
                        startY = y
                    }
                }
            }
        }
    }

    private companion object {
        val arity = mapOf(
            'M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'S' to 4,
            'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0
        )
    }
}

internal class SvgMatrix(
    private val a: Float = 1f,
    private val b: Float = 0f,
    private val c: Float = 0f,
    private val d: Float = 1f,
    private val x: Float = 0f,
    private val y: Float = 0f
) {
    val values = floatArrayOf(a, c, x, b, d, y, 0f, 0f, 1f).onEach { it.coordinate() }

    private operator fun times(other: SvgMatrix) = SvgMatrix(
        a * other.a + c * other.b,
        b * other.a + d * other.b,
        a * other.c + c * other.d,
        b * other.c + d * other.d,
        a * other.x + c * other.y + x,
        b * other.x + d * other.y + y
    )

    fun transformed(text: String): SvgMatrix {
        var result = this
        var offset = 0
        var count = 0
        while (offset < text.length) {
            require(++count <= 64)
            val start = text.indexOf('(', offset)
            val end = text.indexOf(')', start + 1)
            require(start >= offset && end > start)
            val name = text.substring(offset, start).trim().removePrefix(",").trim()
            val p = text.substring(start + 1, end).numbers(6)
            result *= operation(name, p)
            offset = end + 1
        }
        return result
    }

    private fun operation(name: String, p: List<Float>): SvgMatrix = when {
        name == "translate" && p.size in 1..2 -> SvgMatrix(x = p[0], y = p.getOrElse(1) { 0f })

        name == "scale" && p.size in 1..2 -> SvgMatrix(a = p[0], d = p.last())

        name == "matrix" && p.size == 6 -> SvgMatrix(p[0], p[1], p[2], p[3], p[4], p[5])

        name == "rotate" && (p.size == 1 || p.size == 3) -> {
            val angle = Math.toRadians(p[0].toDouble())
            val s = sin(angle).toFloat()
            val k = cos(angle).toFloat()
            val cx = p.getOrElse(1) { 0f }
            val cy = p.getOrElse(2) { 0f }
            SvgMatrix(k, s, -s, k, cx - k * cx + s * cy, cy - s * cx - k * cy)
        }

        else -> error("transform")
    }
}
