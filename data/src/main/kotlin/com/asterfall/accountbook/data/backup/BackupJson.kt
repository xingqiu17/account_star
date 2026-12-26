package com.asterfall.accountbook.data.backup

import java.io.Reader

private const val MAX_STRING = 512
private const val MAX_FIELDS = 12
private const val HEX_DIGITS = 4
private const val RADIX = 16
private const val FIRST_PRINTABLE = 32
private const val LONG_LENGTH = 20
private val integer = Regex("-?(0|[1-9][0-9]*)")

internal typealias Fields = Map<String, Any?>

// 仅允许扁平对象数组和一层 checksums，拒绝通用 JSON 中的其他嵌套与数字形式。
internal class BackupJson(private val input: Reader) {
    private var next = input.read()

    private fun pop(): Char {
        require(next >= 0)
        val current = next.toChar()
        next = input.read()
        return current
    }

    private fun token(): Int {
        while (next >= 0 && next.toChar() in " \t\r\n") pop()
        return next
    }

    private fun expect(char: Char) {
        require(token() == char.code)
        pop()
    }

    fun finish() = require(token() < 0)

    fun array(accept: (Fields) -> Unit) {
        expect('[')
        if (token() != ']'.code) {
            accept(fields())
            while (token() == ','.code) {
                pop()
                accept(fields())
            }
        }
        expect(']')
    }

    fun fields(manifest: Boolean = false): Fields {
        expect('{')
        val values = mutableMapOf<String, Any?>()
        while (token() != '}'.code) {
            if (values.isNotEmpty()) expect(',')
            val key = string()
            require(values.size < MAX_FIELDS && key !in values)
            expect(':')
            if (manifest && key == "checksums") {
                values[key] = fields()
            } else {
                values[key] = scalar()
            }
        }
        expect('}')
        return values
    }

    private fun scalar(): Any? = when (token().toChar()) {
        'n' -> {
            "null".forEach { require(pop() == it) }
            null
        }

        '"' -> string()

        't', 'f' -> {
            val word = if (next == 't'.code) "true" else "false"
            word.forEach { require(pop() == it) }
            word == "true"
        }

        else -> {
            val number = buildString {
                if (next == '-'.code) append(pop())
                while (next in '0'.code..'9'.code) {
                    require(length < LONG_LENGTH)
                    append(pop())
                }
            }
            require(integer.matches(number))
            number.toLong()
        }
    }

    private fun string(): String {
        expect('"')
        val text = buildString {
            while (next != '"'.code) {
                require(length < MAX_STRING && next >= FIRST_PRINTABLE)
                val char = pop()
                append(if (char == '\\') escape() else char)
            }
        }
        pop()
        if (text.any { it.isSurrogate() }) require(Charsets.UTF_8.newEncoder().canEncode(text))
        return text
    }

    private fun escape(): Char = when (val char = pop()) {
        '"', '/', '\\' -> char

        'n' -> '\n'

        'r' -> '\r'

        't' -> '\t'

        'b' -> '\b'

        'f' -> '\u000c'

        'u' -> {
            val hex = buildString { repeat(HEX_DIGITS) { append(pop()) } }
            require(hex.all { it in "0123456789abcdefABCDEF" })
            hex.toInt(RADIX).toChar()
        }

        else -> error("JSON 转义无效")
    }
}

internal inline fun <reified T> Fields.field(key: String) = requireNotNull(get(key) as? T)

internal inline fun <reified T : Any> Fields.nullableField(key: String): T? {
    require(containsKey(key))
    return get(key)?.let { requireNotNull(it as? T) }
}

// 所有业务名称都已经 NameRules 校验，不含控制字符。
internal fun String.quoted() = "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""
