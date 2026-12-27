@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import android.util.Xml
import java.io.StringReader
import org.xmlpull.v1.XmlPullParser

internal object SvgIconParser {
    const val MAX_BYTES = 1_000_000

    fun parse(bytes: ByteArray, read: (String, SvgDocument) -> Unit = ::pull): SvgDocument {
        require(bytes.size <= MAX_BYTES)
        val xml = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        require(!xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
        require('&' !in xml && '\u0000' !in xml)
        val document = SvgDocument()
        read(xml, document)
        require(document.complete)
        return document
    }

    private fun pull(xml: String, document: SvgDocument) {
        val parser = Xml.newPullParser().apply {
            // 保留完整限定名，不能让任意前缀绕过属性白名单。
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(StringReader(xml))
        }
        while (true) {
            when (parser.nextToken()) {
                XmlPullParser.START_TAG -> {
                    require(parser.attributeCount <= 32)
                    val attributes = (0 until parser.attributeCount).associate {
                        parser.getAttributeName(it) to parser.getAttributeValue(it)
                    }
                    require(attributes.size == parser.attributeCount)
                    document.start(parser.name, attributes)
                }

                XmlPullParser.END_TAG -> document.end()

                XmlPullParser.END_DOCUMENT -> return

                XmlPullParser.COMMENT -> Unit

                XmlPullParser.PROCESSING_INSTRUCTION -> require(isXmlDeclaration(parser.text))

                XmlPullParser.TEXT, XmlPullParser.IGNORABLE_WHITESPACE -> require(
                    document.ignoringText || parser.isWhitespace
                )

                else -> error("XML")
            }
        }
    }
}

internal fun isXmlDeclaration(text: String): Boolean {
    val trimmed = text.trim()
    val isXml = trimmed.startsWith("xml", ignoreCase = true) &&
        (trimmed.length == 3 || trimmed[3].isWhitespace())
    return isXml && !blocked.containsMatchIn(trimmed)
}

private val geometry = mapOf(
    "svg" to setOf("viewBox", "width", "height", "version", "x", "y"),
    "g" to emptySet(),
    "path" to setOf("d"),
    "circle" to setOf("cx", "cy", "r"),
    "ellipse" to setOf("cx", "cy", "rx", "ry"),
    "rect" to setOf("x", "y", "width", "height", "rx", "ry"),
    "line" to setOf("x1", "y1", "x2", "y2"),
    "polyline" to setOf("points"),
    "polygon" to setOf("points")
)
private val metadataElements = setOf("title", "desc", "metadata")
private val forbiddenElements = setOf("script", "image", "use", "foreignObject", "style", "animate")
private val ignoredAttributes = setOf(
    "class",
    "p-id",
    "t",
    "xml:space",
    "preserveAspectRatio",
    "role",
    "focusable",
    "clip-rule",
    "stroke-miterlimit",
    "stroke-dasharray",
    "stroke-dashoffset",
    "vector-effect",
    "enable-background",
    "color",
    "display",
    "visibility"
)
private val safePrefixedAttr = Regex("(?:aria|data)-[a-zA-Z0-9_-]+")
private val blocked =
    Regex("""@import|url\s*\(|https?://|file://|data:|NaN|Infinity""", RegexOption.IGNORE_CASE)
private val hex = Regex("#[0-9a-fA-F]{3,4}|#[0-9a-fA-F]{6}|#[0-9a-fA-F]{8}")
private val colors = mapOf(
    "black" to "#000", "white" to "#fff", "red" to "#f00", "green" to "#008000",
    "blue" to "#00f", "gray" to "#808080", "grey" to "#808080", "yellow" to "#ff0",
    "orange" to "#ffa500", "purple" to "#800080", "pink" to "#ffc0cb", "cyan" to "#0ff",
    "silver" to "#c0c0c0", "navy" to "#000080", "teal" to "#008080", "maroon" to "#800000",
    "olive" to "#808000", "lime" to "#0f0", "aqua" to "#0ff", "fuchsia" to "#f0f",
    "transparent" to "#0000", "currentcolor" to "#000"
)

internal fun svgColor(value: String): Int? {
    if (value.equals("none", ignoreCase = true)) return null
    return parseColor(colors[value.lowercase()] ?: value)
}

private fun parseColor(code: String): Int {
    val lowered = code.lowercase()
    return when {
        lowered.startsWith("rgb(") && lowered.endsWith(')') -> {
            val rgb = lowered.substring(4, lowered.lastIndex).numbers(3)
            require(rgb.size == 3 && rgb.all { it in 0f..255f })
            rgb.fold(255) { v, n -> (v shl 8) or n.toInt() }
        }

        lowered.startsWith("rgba(") && lowered.endsWith(')') -> {
            val rgba = lowered.substring(5, lowered.lastIndex).numbers(4)
            require(rgba.size == 4 && rgba.take(3).all { it in 0f..255f } && rgba[3] in 0f..1f)
            val alpha = (rgba[3] * 255f).toInt().coerceIn(0, 255)
            rgba.take(3).fold(alpha) { v, n -> (v shl 8) or n.toInt() }
        }

        else -> {
            require(hex.matches(code))
            val raw = code.drop(1)
            val digits = if (raw.length <= 4) raw.map { "$it$it" }.joinToString("") else raw
            val alpha = if (digits.length == 8) digits.takeLast(2) else "ff"
            (alpha + digits.take(6)).toLong(16).toInt()
        }
    }
}

private fun checkStyle(name: String, value: String) {
    when (name) {
        "fill", "stroke" -> svgColor(value)
        "opacity", "fill-opacity", "stroke-opacity" -> require(value.scalar() in 0f..1f)
        "stroke-width" -> require(value.scalar() >= 0)
        "stroke-linecap" -> require(value in setOf("butt", "round", "square"))
        "stroke-linejoin" -> require(value in setOf("miter", "round", "bevel"))
        "fill-rule" -> require(value == "nonzero" || value == "evenodd")
        else -> error("style")
    }
}

internal class SvgNode(val name: String, val matrix: SvgMatrix) {
    val style = mutableMapOf<String, String>()
    val lengths = mutableMapOf<String, Float>()
    var path: String? = null
    var opacity = 1f
    val children = mutableListOf<SvgNode>()

    fun style(key: String, value: String) {
        if (key in ignoredAttributes) return
        checkStyle(key, value)
        if (key == "opacity") opacity = value.scalar() else style[key] = value
    }
}

internal class SvgDocument {
    private val stack = ArrayDeque<SvgNode>()
    private val paths = SvgPaths()
    private var count = 0
    private var skipDepth = 0
    private var inEmptyDefs = false
    val ignoringText get() = skipDepth > 0
    val complete get() = stack.isEmpty() && skipDepth == 0 && !inEmptyDefs && count > 1
    lateinit var root: SvgNode
        private set
    var viewBox = emptyList<Float>()
        private set

    fun start(name: String, attributes: Map<String, String>) {
        require(++count <= 512 && stack.size + skipDepth < 24)
        require(!inEmptyDefs && name !in forbiddenElements)
        when {
            skipDepth > 0 -> {
                checkIgnoredAttributes(attributes)
                skipDepth++
            }

            name in metadataElements -> {
                require(stack.lastOrNull()?.name in setOf("svg", "g"))
                checkIgnoredAttributes(attributes)
                skipDepth = 1
            }

            name == "defs" -> {
                require(stack.lastOrNull()?.name in setOf("svg", "g"))
                checkIgnoredAttributes(attributes)
                inEmptyDefs = true
            }

            else -> startGeometry(name, attributes)
        }
    }

    private fun startGeometry(name: String, attributes: Map<String, String>) {
        val parent = stack.lastOrNull()
        require((name == "svg") == (count == 1))
        require(count == 1 || parent?.name == "svg" || parent?.name == "g")
        val allowed = requireNotNull(geometry[name])
        val matrix = parent?.matrix ?: SvgMatrix()
        val node = SvgNode(name, matrix.transformed(attributes["transform"].orEmpty().trim()))
        if (parent != null) node.style.putAll(parent.style)
        for ((key, raw) in attributes) {
            val value = raw.trim()
            when (key) {
                "xmlns", "xmlns:svg" -> require(value == "http://www.w3.org/2000/svg")

                "xmlns:xlink" -> require(value == "http://www.w3.org/1999/xlink")

                else -> {
                    require(!blocked.containsMatchIn(value))
                    attribute(node, allowed, key, value, hasViewBox = "viewBox" in attributes)
                }
            }
        }
        attributes["style"]?.let { css ->
            require(css.length <= 4096)
            for (field in css.split(';').filterNot { it.isBlank() }) {
                node.style(field.substringBefore(':').trim(), field.substringAfter(':').trim())
            }
        }
        if (parent == null) viewport(node) else parent.children += node
        stack.addLast(node)
    }

    private fun checkIgnoredAttributes(attributes: Map<String, String>) {
        for ((key, raw) in attributes) {
            require(!key.startsWith("on", ignoreCase = true))
            require(!blocked.containsMatchIn(raw))
        }
    }

    private fun attribute(
        node: SvgNode,
        allowed: Set<String>,
        key: String,
        value: String,
        hasViewBox: Boolean
    ) {
        when {
            key == "style" || key == "transform" -> Unit
            key == "id" -> require(value.length in 1..128)
            key in ignoredAttributes || safePrefixedAttr.matches(key) -> Unit
            key !in allowed -> node.style(key, value)
            key == "viewBox" -> viewBox = value.numbers(4).also { require(it.size == 4) }
            key == "d" -> node.path = if (value.isBlank()) null else paths.parse(value)
            key == "points" -> node.path = paths.points(value, node.name == "polygon")
            else -> assignLength(node, key, value, hasViewBox)
        }
    }

    private fun assignLength(node: SvgNode, key: String, value: String, hasViewBox: Boolean) {
        val relativeViewportSize = node.name == "svg" && hasViewBox &&
            (key == "width" || key == "height")
        if (relativeViewportSize && value.endsWithAny("%", "em", "pt")) return
        val number = value.scalar()
        if (key in setOf("width", "height", "r", "rx", "ry")) require(number >= 0)
        node.lengths[key] = number
    }

    private fun viewport(node: SvgNode) {
        root = node
        if (viewBox.isEmpty()) {
            viewBox =
                listOf(0f, 0f, node.lengths.getValue("width"), node.lengths.getValue("height"))
        }
        require(viewBox[2] >= 0.01f && viewBox[3] >= 0.01f)
        require(
            node.lengths.filterKeys { it != "x" && it != "y" }.values.all { it >= 0.01f }
        )
    }

    fun end() {
        when {
            inEmptyDefs -> inEmptyDefs = false
            skipDepth > 0 -> skipDepth--
            else -> stack.removeLast()
        }
    }
}

private fun String.endsWithAny(vararg suffixes: String) =
    suffixes.any { endsWith(it, ignoreCase = true) }
