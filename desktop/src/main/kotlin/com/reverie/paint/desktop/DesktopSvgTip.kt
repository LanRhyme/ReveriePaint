// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.supported
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.document.JdkProjectXml
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.xml.XMLConstants
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Element
import org.w3c.dom.Node

private const val SVG_NS = "http://www.w3.org/2000/svg"
private const val INKSCAPE_NS = "http://www.inkscape.org/namespaces/inkscape"
private const val SODIPODI_NS = "http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd"
private val metadataNamespaces = setOf(
    "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
    "http://creativecommons.org/ns#",
    "http://purl.org/dc/elements/1.1/",
)
private const val MAX_BYTES = 128 * 1024
private const val MAX_COORDINATE = 1_000_000.0
private val number = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]{1,2})?""")
private val hexColor = Regex("""#(?:[0-9a-f]{3}|[0-9a-f]{6})""")

/** Only the resulting opaque PNG enters the library. Never pass user XML to SVGDOM or a resource loader. */
internal fun readSvgTip(file: File): BufferedImage {
    if (file.length() > MAX_BYTES) fail(FileError.LIMIT)
    val bytes = file.inputStream().use { it.readNBytes(MAX_BYTES + 1) }
    return readSvgTip(bytes)
}

internal fun readSvgTip(bytes: ByteArray): BufferedImage {
    if (bytes.size > MAX_BYTES) fail(FileError.LIMIT)
    val root = JdkProjectXml.read(bytes, "svg")
    root.ownerDocument.elements { supported(it === root) }
    root.checkAttributes("version", "viewBox", "width", "height")
    if (root.hasAttribute("xmlns")) supported(root.getAttribute("xmlns") == SVG_NS)

    val box = if (root.hasAttribute("viewBox")) {
        val values = SvgNumbers(root.getAttribute("viewBox"))
        DoubleArray(4) { values.next() }.also { values.finish() }
    } else null
    valid(root.hasAttribute("width") == root.hasAttribute("height"))
    val width = root.length("width", box?.get(2))
    val height = root.length("height", box?.get(3))
    val vw = box?.get(2) ?: width
    val vh = box?.get(3) ?: height
    valid(minOf(width, height, vw, vh) >= .001)
    val reduction = minOf(1.0, IMPORT_PATTERN_EDGE / maxOf(width, height))
    val w = (width * reduction).roundToInt().coerceAtLeast(1)
    val h = (height * reduction).roundToInt().coerceAtLeast(1)
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    try {
        // readImageTip uses alpha alone if even one pixel is transparent. Preserve gray coverage on white.
        g.color = Color.WHITE
        g.fillRect(0, 0, w, h)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val scale = minOf(w / vw, h / vh)
        g.translate((w - vw * scale) / 2, (h - vh * scale) / 2)
        g.scale(scale, scale)
        if (box != null) g.translate(-box[0], -box[1])
        SvgPainter(g).group(root, Ink())
    } finally {
        g.dispose()
    }
    supported((image.raster.dataBuffer as DataBufferInt).data.any { it != -1 })
    return image
}

private fun Node.elements(allowText: Boolean = false, visit: (Element) -> Unit) {
    var node = firstChild
    while (node != null) {
        when (node.nodeType) {
            Node.ELEMENT_NODE -> visit(node as Element)
            Node.TEXT_NODE -> supported(allowText || node.nodeValue.isBlank())
            Node.COMMENT_NODE -> Unit
            else -> fail(FileError.FEATURES)
        }
        node = node.nextSibling
    }
}

private fun Element.checkAttributes(vararg allowed: String) {
    supported(namespaceURI == null || namespaceURI == SVG_NS)
    for (i in 0 until attributes.length) {
        val attribute = attributes.item(i)
        when (attribute.namespaceURI) {
            XMLConstants.XMLNS_ATTRIBUTE_NS_URI, INKSCAPE_NS, SODIPODI_NS -> continue
        }
        val name = attribute.nodeName
        supported(name == "id" || name == "fill" || name == "fill-opacity" || name == "fill-rule" || name in allowed)
    }
}

private fun Element.length(key: String, default: Double? = null): Double {
    if (!hasAttribute(key)) return default ?: fail(FileError.DAMAGED)
    val text = getAttribute(key).trim().removeSuffix("px")
    valid(text.isNotEmpty() && !text.last().isWhitespace())
    return SvgNumbers(text).single()
}

private fun Element.opacity(key: String, default: Double): Double {
    if (!hasAttribute(key)) return default
    return SvgNumbers(getAttribute(key)).single().also { valid(it in 0.0..1.0) }
}

private fun gray(value: String): Int? = when (val text = value.trim().lowercase()) {
    "none" -> null
    "black" -> 0
    "white" -> 255
    "gray", "grey" -> 128
    else -> {
        supported(hexColor.matches(text))
        val channel = text.substring(1, if (text.length == 4) 2 else 3)
        supported(text.drop(1) == channel.repeat(3))
        channel.toInt(16) * if (channel.length == 1) 17 else 1
    }
}

private data class Ink(val gray: Int? = 0, val opacity: Double = 1.0, val rule: Int = Path2D.WIND_NON_ZERO)

private fun Element.ink(parent: Ink) = Ink(
    when {
        tagName == "path" && hasAttribute("style") -> {
            val style = getAttribute("style").trim().removeSuffix(";")
            supported(!hasAttribute("fill") && style.substringBefore(':').trim() == "fill")
            gray(style.substringAfter(':'))
        }
        hasAttribute("fill") -> gray(getAttribute("fill"))
        else -> parent.gray
    },
    opacity("fill-opacity", parent.opacity),
    if (!hasAttribute("fill-rule")) parent.rule else when (getAttribute("fill-rule")) {
        "nonzero" -> Path2D.WIND_NON_ZERO
        "evenodd" -> Path2D.WIND_EVEN_ODD
        else -> fail(FileError.FEATURES)
    },
)

private class SvgPainter(private val g: Graphics2D) {
    private var elementsLeft = 256
    private var segmentsLeft = 512
    private var pixelsLeft = 16L * 1024 * 1024

    fun group(container: Element, inherited: Ink) {
        val ink = container.ink(inherited)
        container.elements { child ->
            if (--elementsLeft < 0) fail(FileError.LIMIT)
            val root = container.tagName == "svg"
            when {
                root && child.tagName == "defs" -> {
                    child.checkAttributes()
                    child.elements { fail(FileError.FEATURES) }
                }
                root && child.namespaceURI == SODIPODI_NS && child.localName == "namedview" ->
                    child.elements { fail(FileError.FEATURES) }
                root && child.tagName == "metadata" -> {
                    child.checkAttributes()
                    skipMetadata(child)
                }
                child.tagName == "g" -> drawGroup(child, ink)
                else -> draw(child, child.ink(ink))
            }
        }
    }

    private fun skipMetadata(container: Element) {
        container.elements(allowText = true) { child ->
            if (--elementsLeft < 0) fail(FileError.LIMIT)
            supported(child.namespaceURI in metadataNamespaces)
            skipMetadata(child)
        }
    }

    private fun drawGroup(element: Element, ink: Ink) {
        element.checkAttributes("transform")
        if (!element.hasAttribute("transform")) return group(element, ink)
        val text = element.getAttribute("transform").trim()
        supported(text.startsWith("translate(") && text.endsWith(')'))
        val args = SvgNumbers(text.substringAfter('(').dropLast(1))
        val x = args.next()
        val y = args.next()
        args.finish()
        val original = g.transform
        try {
            g.translate(x, y)
            group(element, ink)
        } finally {
            g.transform = original
        }
    }

    private fun draw(e: Element, ink: Ink) {
        e.elements { fail(FileError.FEATURES) }
        val shape: Shape = when (e.tagName) {
            "rect" -> {
                e.checkAttributes("opacity", "x", "y", "width", "height")
                val w = e.length("width")
                val h = e.length("height")
                valid(w > 0 && h > 0)
                Rectangle2D.Double(e.length("x", 0.0), e.length("y", 0.0), w, h)
            }
            "circle", "ellipse" -> {
                val circle = e.tagName == "circle"
                if (circle) e.checkAttributes("opacity", "cx", "cy", "r")
                else e.checkAttributes("opacity", "cx", "cy", "rx", "ry")
                val rx = e.length(if (circle) "r" else "rx")
                val ry = if (circle) rx else e.length("ry")
                valid(rx > 0 && ry > 0)
                Ellipse2D.Double(e.length("cx", 0.0) - rx, e.length("cy", 0.0) - ry, 2 * rx, 2 * ry)
            }
            "path" -> {
                e.checkAttributes("opacity", "d", "style")
                path(e.getAttribute("d"), ink.rule)
            }
            else -> fail(FileError.FEATURES)
        }
        val alpha = (e.opacity("opacity", 1.0) * ink.opacity * 255).roundToInt()
        val bounds = g.transform.createTransformedShape(shape).bounds2D
        if (bounds.minX < -32768 || bounds.minY < -32768 || bounds.maxX > 32768 || bounds.maxY > 32768) {
            fail(FileError.LIMIT)
        }
        pixelsLeft -= (bounds.width.toLong() + 1) * (bounds.height.toLong() + 1)
        if (pixelsLeft < 0) fail(FileError.LIMIT)
        val v = ink.gray ?: return
        g.color = Color(v, v, v, alpha)
        g.fill(shape)
    }

    /** Fill-only paths. Each segment consumes an exact parameter tuple, including implicit repeats. */
    private fun path(data: String, rule: Int): Path2D.Double {
        val args = SvgNumbers(data, path = true)
        val result = Path2D.Double(rule)
        var repeat: Char? = null
        while (true) {
            val op = args.command(repeat) ?: break
            if (--segmentsLeft < 0) fail(FileError.LIMIT)
            val current = result.currentPoint
            valid(current != null || op == 'M' || op == 'm')
            val lastX = current?.x ?: 0.0
            val lastY = current?.y ?: 0.0
            val x = if (op.isLowerCase()) lastX else 0.0
            val y = if (op.isLowerCase()) lastY else 0.0
            when (op) {
                'M', 'm' -> result.moveTo(args.next(x), args.next(y))
                'L', 'l' -> result.lineTo(args.next(x), args.next(y))
                'H', 'h' -> result.lineTo(args.next(x), lastY)
                'V', 'v' -> result.lineTo(lastX, args.next(y))
                'Q', 'q' -> result.quadTo(args.next(x), args.next(y), args.next(x), args.next(y))
                'C', 'c' -> result.curveTo(
                    args.next(x), args.next(y), args.next(x), args.next(y), args.next(x), args.next(y),
                )
                'Z', 'z' -> result.closePath()
                else -> fail(FileError.FEATURES)
            }
            repeat = when (op) {
                'M' -> 'L'
                'm' -> 'l'
                'Z', 'z' -> null
                else -> op
            }
        }
        valid(result.currentPoint != null)
        return result
    }
}

/** Accept only finite decimals and consume all input. Commas are allowed only between two numbers. */
private class SvgNumbers(private val text: String, private val path: Boolean = false) {
    private var pos = 0
    private var afterNumber = false

    private fun spaces() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    fun next(origin: Double = 0.0): Double {
        val start = pos
        spaces()
        if (afterNumber) {
            if (text.getOrNull(pos) == ',') {
                pos++
                spaces()
            } else if (start == pos) {
                valid(path && pos < text.length && text[pos] in "+-.")
            }
        }
        val token = number.matchAt(text, pos) ?: fail(FileError.DAMAGED)
        if (token.range.last - pos >= 32) fail(FileError.LIMIT)
        pos = token.range.last + 1
        afterNumber = true
        val value = token.value.toDouble()
        valid(abs(value) <= MAX_COORDINATE && abs(origin + value) <= MAX_COORDINATE)
        return origin + value
    }

    fun single() = next().also { finish() }

    fun finish() {
        spaces()
        valid(pos == text.length)
    }

    fun command(implicit: Char?): Char? {
        val start = pos
        spaces()
        if (pos == text.length) return null
        if (text[pos].isLetter()) {
            afterNumber = false
            return text[pos++]
        }
        pos = start
        return implicit ?: fail(FileError.DAMAGED)
    }
}
