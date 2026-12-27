package com.asterfall.accountbook.data.backup

import java.io.FilterReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

internal const val MAX_SPREADSHEET = 128 * MIB
private const val MAX_TOTAL = 192 * MIB
internal const val ENTRY_LIMIT = 256
private const val XML_DEPTH = 64
private const val DOCTYPE = "<!DOCTYPE"

internal abstract class SheetXml : DefaultHandler() {
    private var depth = 0
    final override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        throw SAXException("External entity")

    final override fun startElement(
        uri: String,
        localName: String,
        qName: String,
        attributes: Attributes
    ) {
        bounded(++depth <= XML_DEPTH)
        start(localName, attributes)
    }

    final override fun endElement(uri: String, localName: String, qName: String) {
        end(localName)
        depth--
    }

    open fun start(tag: String, attrs: Attributes) = Unit
    open fun end(tag: String) = Unit
}

// Android Expat 不一定支持 disallow-doctype-decl；只向解析器交付检查过的 UTF-8 字符流。
private fun InputStream.xmlReader() =
    InputStreamReader(this, Charsets.UTF_8.strictDecoder()).buffered().apply {
        mark(1)
        if (read() != '\uFEFF'.code) reset()
    }

private class SafeXml(input: InputStream) : FilterReader(input.xmlReader()) {
    private var matched = 0

    override fun read(): Int {
        val one = CharArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].code
    }

    override fun read(buffer: CharArray, offset: Int, length: Int): Int {
        val size = super.read(buffer, offset, length)
        for (index in offset until offset + size) {
            val char = buffer[index]
            matched = when (char) {
                '<' -> 1
                DOCTYPE[matched] -> matched + 1
                else -> 0
            }
            require(matched < DOCTYPE.length)
        }
        return size
    }
}

private class XmlInput(input: InputStream, private val charge: (Int) -> Unit) :
    CheckedInputStream(input, CRC32()) {
    var bytes = 0L
        private set

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, length)
        if (count > 0) {
            bytes += count
            bounded(bytes <= MAX_TRANSACTIONS_BYTES)
            charge(count)
        }
        return count
    }
}

internal class XlsxXml(private val zip: ZipFile) {
    private var remaining = MAX_TOTAL
    private val factory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
    }

    init {
        bounded(zip.size() <= ENTRY_LIMIT)
        val entries = zip.entries().asSequence().toList()
        require(entries.distinctBy { it.name }.size == entries.size)
        entries.forEach {
            bounded(it.size in 0..remaining && it.size <= MAX_TRANSACTIONS_BYTES)
            remaining -= it.size
        }
        remaining = MAX_TOTAL
    }

    fun parse(path: String, handler: SheetXml) {
        val entry = requireNotNull(zip.getEntry(path))
        XmlInput(zip.getInputStream(entry)) { size ->
            remaining -= size
            bounded(remaining >= 0)
        }.use { input ->
            factory.newSAXParser().parse(InputSource(SafeXml(input)), handler)
            require(input.bytes == entry.size && input.checksum.value == entry.crc)
        }
    }
}
