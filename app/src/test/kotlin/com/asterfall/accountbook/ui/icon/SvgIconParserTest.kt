@file:Suppress("MagicNumber")

package com.asterfall.accountbook.ui.icon

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

class SvgIconParserTest {
    // JVM 的 android.util.Xml 是桩，使用 JDK 事件源跑同一份限流、白名单、样式和几何解析。
    private fun parse(xml: String) = SvgIconParser.parse(xml.toByteArray()) { text, document ->
        val factory = SAXParserFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.newSAXParser().parse(
            InputSource(StringReader(text)),
            object : DefaultHandler() {
                override fun startElement(
                    uri: String,
                    local: String,
                    name: String,
                    attrs: Attributes
                ) {
                    document.start(
                        name,
                        (0 until attrs.length).associate {
                            attrs.getQName(it) to
                                attrs.getValue(it)
                        }
                    )
                }

                override fun endElement(uri: String, local: String, name: String) = document.end()
            }
        )
    }

    private fun svg(body: String) = "<svg viewBox='0 0 32 32'>$body</svg>"

    private fun reject(xml: String) {
        assertTrue(xml.take(80), runCatching { parse(xml) }.isFailure)
    }

    @Test
    fun allowsStandardNamespacesShapesStylesAndTransforms() {
        val doc = parse(
            """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"
                width="64px" height="32" viewBox="0 0 64 32">
                <g style="stroke:#fff;stroke-width:1;stroke-linecap:round;stroke-linejoin:bevel;fill:none"
                  transform="translate(1 2) scale(2) rotate(10 2 3) matrix(1 0 0 1 0 0)">
                <path fill-rule="evenodd" d="M0 0L1 1Z"/><circle cx="1" cy="2" r="2"/>
                <ellipse rx="1" ry="2"/><rect width="4" height="5" opacity=".4"/>
                <line x1="0" x2="1"/><polygon points="0,0 1,1 1,2"/><polyline points="1,1 2,2"/>
                </g></svg>"""
        )
        val nodes = doc.root.children.single().children
        assertEquals(7, nodes.size)
        assertEquals("round", nodes.last().style["stroke-linecap"])
        assertEquals(64f, doc.viewBox[2])
    }

    @Test
    fun expandsRelativeCurvesCompactArcsAndImplicitLines() {
        val d = "m1 2 3 4h1v2c1 2 3 4 5 6s1 1 2 2q1 1 2 2t3 3a5 6 0 0110 10zM1 1A2 2 30 1 0 3 4Z"
        val path = requireNotNull(parse(svg("<path d='$d'/>")).root.children.single().path)
        assertTrue(path.startsWith("M1.0 2.0L4.0 6.0H5.0V8.0"))
        assertEquals(2, path.count { it == 'A' })
        assertTrue(path.endsWith("A2.0 2.0 30.0 1.0 0.0 3.0 4.0Z"))
    }

    @Test
    fun rejectsExternalResourcesEntitiesScriptsAndUnknownAttributes() {
        listOf("script", "image", "use", "foreignObject", "style", "animate").forEach {
            reject(svg("<$it/>"))
        }
        listOf(
            "onload='go()'", "onclick='run()'", "id='http://bad'",
            "fill='url(#a)'", "id='file://a'",
            "style='fill:uRL(https://bad)'", "style='@import x'", "fill='data:x'", "a:fill='red'",
            "xmlns='https://bad'", "xmlns:xlink='file://bad'", "id='&#104;ttp://bad'"
        ).forEach { reject(svg("<circle $it/>")) }
        reject("<!DOCTYPE svg>${svg("<g/>")}")
        reject("<!ENTITY name SYSTEM 'file:///bad'>${svg("<g/>")}")
        reject(svg("<g/>") + " ".repeat(1_000_000))
    }

    @Test
    fun enforcesGlobalDepthElementAndExpandedPathBudgets() {
        parse(svg("<circle/>".repeat(511)))
        reject(svg("<circle/>".repeat(512)))
        parse(svg("<g>".repeat(23) + "</g>".repeat(23)))
        reject(svg("<g>".repeat(24) + "</g>".repeat(24)))
        val path = "<path d='M${"1 1 ".repeat(2048)}'/>"
        parse(svg(path + path))
        reject(svg(path + path + "<path d='m0 0'/>"))
        reject(svg("<path d='M${"0 0 ".repeat(4097)}'/>"))
    }

    @Test
    fun rejectsNonFiniteExtremeAndMalformedGeometry() {
        listOf("NaN", "1e999", "Infinity", "-100001").forEach { reject(svg("<circle r='$it'/>")) }
        listOf("M1", "M1 1z1", "M0 1B2", "M90000 0l90000 1", "M0 0A1 2 3 4 5 6 7").forEach {
            reject(svg("<path d='$it'/>"))
        }
        reject(svg("<g transform='scale(999)'><g transform='scale(999)'/></g>"))
        reject(svg("<rect transform='skewX(1)'/>"))
        reject("<svg viewBox='0 0 1 0'><g/></svg>")
        reject("<svg viewBox='0 0 1 1' width='1e-40' height='1e-40'><g/></svg>")
    }

    @Test
    fun acceptsCommonRealWorldSvgMetadataAndRejectsUnsafeProcessingInstructions() {
        assertTrue(isXmlDeclaration("""xml version="1.0" encoding="UTF-8" standalone="no""""))
        assertTrue(!isXmlDeclaration("""xml-stylesheet type="text/css" href="a.css""""))
        val doc = parse(
            """<?xml version="1.0" encoding="UTF-8"?>
                <svg xmlns="http://www.w3.org/2000/svg" xmlns:svg="http://www.w3.org/2000/svg"
                  t="1700000000" class="icon" p-id="1001" width="100%" height="1em"
                  x="0" y="0" viewBox="0 0 24 24" aria-hidden="true" data-name="coffee">
                  <title>Coffee</title>
                  <desc>Cup icon</desc>
                  <defs/>
                  <path d="M2 2L22 22Z" p-id="1002" fill="NONE" stroke="rgba(10, 20, 30, 0.5)"
                    stroke-miterlimit="10" clip-rule="evenodd"/>
                  <path d=""/>
                </svg>"""
        )
        assertEquals(24f, doc.viewBox[2])
        assertEquals(2, doc.root.children.size)
        assertEquals(null, doc.root.children[1].path)
        reject(svg("<title><script>bad()</script></title>"))
        reject(svg("<defs><linearGradient id='g'/></defs><circle r='1'/>"))
        reject("<svg width='100%' height='100%'><circle r='1'/></svg>")
    }
}
