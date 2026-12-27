@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object IconSourceDecoder {
    val types = arrayOf("image/png", "image/webp", "image/jpeg", "image/svg+xml")
    private const val MAX_BYTES = 10_000_000
    private const val HEADER_SIZE = 12
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    private val jpeg = byteArrayOf(-1, -40, -1)

    suspend fun decode(context: Context, uri: Uri): Bitmap {
        val bytes = withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            requireNotNull(context.contentResolver.openInputStream(uri)).use(::read)
        }
        return withContext(Dispatchers.Default) {
            when (format(bytes)) {
                "svg" -> SvgIconParser.parse(bytes).render()
                "jpeg" -> bitmap(bytes).orient(orientation(bytes))
                else -> bitmap(bytes)
            }
        }
    }

    // 不依赖文件名、MIME 或提供方声明的长度；读满文件头后立即选定上限。
    internal fun read(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var limit = HEADER_SIZE
        while (true) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
            if (n < 0) break
            require(n > 0)
            output.write(buffer, 0, n)
            if (limit == HEADER_SIZE && output.size() >= HEADER_SIZE) {
                val svg = header(output.toByteArray()) == "svg"
                limit = if (svg) SvgIconParser.MAX_BYTES else MAX_BYTES
            }
            require(output.size() <= limit)
        }
        return output.toByteArray()
    }

    private fun header(bytes: ByteArray): String = when {
        bytes.starts(png) -> "png"
        bytes.starts(jpeg) -> "jpeg"
        bytes.tag(0, "RIFF") && bytes.tag(8, "WEBP") -> "webp"
        else -> "svg"
    }

    internal fun format(bytes: ByteArray): String = header(bytes).also {
        require(bytes.size <= MAX_BYTES)
        when (it) {
            "webp" -> checkWebp(bytes)

            "svg" -> {
                require(bytes.size <= SvgIconParser.MAX_BYTES)
                val start = if (bytes.starts(byteArrayOf(-17, -69, -65))) 3 else 0
                val first = (start until bytes.size).firstOrNull { bytes[it].toInt() !in 9..32 }
                require(first != null && bytes[first].toInt() == '<'.code)
            }
        }
    }

    private fun checkWebp(bytes: ByteArray) {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(data.getInt(4) == bytes.size - 8)
        var i = 12
        var image = false
        while (i < bytes.size) {
            require(i <= bytes.size - 8)
            val size = data.getInt(i + 4)
            require(size in 0..bytes.size - i - 8)
            require(!bytes.tag(i, "ANIM") && !bytes.tag(i, "ANMF"))
            if (bytes.tag(i, "VP8X")) require(size == 10 && bytes[i + 8].toInt() and 2 == 0)
            if (bytes.tag(i, "VP8 ") || bytes.tag(i, "VP8L")) {
                require(!image && size > 0)
                image = true
            }
            i += 8 + size + size % 2
        }
        require(image && i == bytes.size)
    }

    private fun bitmap(bytes: ByteArray): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val width = options.outWidth
        val height = options.outHeight
        require(
            width in 1..16384 &&
                height in 1..16384 &&
                width.toLong() * height.toLong() <= 100_000_000L
        )
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(width, height) / options.inSampleSize > 1536) options.inSampleSize *= 2
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    }
}

private fun ByteArray.starts(prefix: ByteArray) =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

private fun ByteArray.tag(i: Int, text: String) =
    i <= size - text.length && text.indices.all { this[i + it].toInt() == text[it].code }

internal fun orientation(bytes: ByteArray): Int {
    val data = ByteBuffer.wrap(bytes)
    var pos = 2
    while (pos + 4 <= bytes.size && bytes[pos] == (-1).toByte()) {
        val marker = bytes[pos + 1].toInt() and 255
        val size = data.u16(pos + 2)
        if (marker == 255) {
            pos++
        } else if (marker in 0xd9..0xda || size !in 2..bytes.size - pos - 2) {
            break
        } else {
            if (marker == 0xe1 && size >= 18 && bytes.tag(pos + 4, "Exif\u0000\u0000")) {
                return ByteBuffer.wrap(bytes, pos + 10, size - 8).slice().tiffOrientation()
            }
            pos += 2 + size
        }
    }
    return 1
}

private fun ByteBuffer.u16(i: Int) = getShort(i).toInt() and 0xffff

private fun ByteBuffer.tiffOrientation(): Int {
    when (u16(0)) {
        0x4949 -> order(ByteOrder.LITTLE_ENDIAN)
        0x4d4d -> order(ByteOrder.BIG_ENDIAN)
        else -> return 1
    }
    val offset = getInt(4)
    return if (u16(2) != 42 || offset !in 8..limit() - 2) 1 else readIfd(offset)
}

private fun ByteBuffer.readIfd(offset: Int): Int {
    repeat(minOf(u16(offset), (limit() - offset - 2) / 12)) {
        val i = offset + 2 + it * 12
        if (u16(i) == 0x112 && u16(i + 2) == 3 && getInt(i + 4) == 1) {
            return u16(i + 8).takeIf { value -> value in 1..8 } ?: 1
        }
    }
    return 1
}

private fun Bitmap.orient(value: Int): Bitmap {
    val matrix = Matrix()
    when (value) {
        2 -> matrix.setScale(-1f, 1f)

        3 -> matrix.setRotate(180f)

        4 -> matrix.setScale(1f, -1f)

        5, 6, 7, 8 -> {
            matrix.setRotate(if (value <= 6) 90f else -90f)
            if (value == 5 || value == 7) matrix.postScale(-1f, 1f)
        }

        else -> return this
    }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
}
