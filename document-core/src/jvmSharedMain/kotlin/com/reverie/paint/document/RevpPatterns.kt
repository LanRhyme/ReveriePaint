// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.nio.ByteBuffer
import java.util.zip.CRC32
import javax.xml.parsers.SAXParserFactory
import kotlin.io.encoding.Base64
import org.w3c.dom.Element
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

internal const val GENERATOR_TAG = "generatorlayer"
internal val revpPatternAttributes = setOf("pattern_png", "color_argb")
private const val GENERATOR_WHITE = "4294967295"

// Android limits a pattern to 24 MiB encoded / 16 MiB decoded, and legacy ink to 17 MiB encoded.
// Share the existing encoded allowance across all large attributes to bound the DOM allocation.
private const val MAX_PATTERN_PNG_BYTES = 16 * 1024 * 1024
private const val MAX_ENCODED_INK_BYTES = 17 * 1024 * 1024
private const val MAX_ENCODED_BYTES = 24 * 1024 * 1024
const val MAX_REVP_TREE_BYTES = MAX_MANIFEST_BYTES + MAX_ENCODED_BYTES

/** Count only the two supported binary attributes before allowing an oversized XML tree into the DOM. */
internal fun ByteArray.checkRevpTreeSize(maxLayers: Int) {
    if (size <= MAX_MANIFEST_BYTES) return
    val factory = SAXParserFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }
    var elements = 0
    var encoded = 0
    factory.newSAXParser().parse(inputStream(), object : DefaultHandler() {
        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (++elements > maxLayers + 1) fail(ProjectIssue.LIMIT)
            val value = when (qName) {
                GENERATOR_TAG -> attributes.getValue("pattern_png")
                "paintlayer" -> attributes.getValue("vector_ink")
                else -> null
            } ?: return
            if (qName == "paintlayer" && value.length > MAX_ENCODED_INK_BYTES) fail(ProjectIssue.LIMIT)
            encoded += value.length
            if (encoded > MAX_ENCODED_BYTES) fail(ProjectIssue.LIMIT)
        }
    })
    if (size - encoded > MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
}

internal fun Element.readRevpPattern(): ByteArray? {
    // A missing attribute denotes a solid generator. An empty or corrupt tile remains an error.
    if (!hasAttribute("pattern_png")) return null
    valid(getAttribute("color_argb") == GENERATOR_WHITE)
    val bytes = getAttribute("pattern_png").readRevpBase64((MAX_PATTERN_PNG_BYTES + 2) / 3 * 4)
    if (bytes.size > MAX_PATTERN_PNG_BYTES) fail(ProjectIssue.LIMIT)
    return bytes
}

internal fun Element.readInlineInk(): ByteArray? =
    getAttributeNode("vector_ink")?.value?.readRevpBase64(MAX_ENCODED_INK_BYTES)

private fun String.readRevpBase64(limit: Int): ByteArray {
    if (length > limit) fail(ProjectIssue.LIMIT)
    valid(isNotEmpty() && length % 4 == 0)
    val bytes = try {
        Base64.decode(this)
    } catch (_: IllegalArgumentException) {
        fail(ProjectIssue.DAMAGED)
    }
    valid(Base64.encode(bytes) == this)
    return bytes
}

/** Count separately padded Base64 attributes without allocating their strings during an editor preflight. */
class RevpPatternBudget {
    var encodedBytes = 0
        private set

    fun tryAdd(pngBytes: Int): Boolean {
        if (pngBytes !in 0..MAX_PATTERN_PNG_BYTES) return false
        val encoded = (pngBytes + 2) / 3 * 4
        if (encoded > MAX_ENCODED_BYTES - encodedBytes) return false
        encodedBytes += encoded
        return true
    }
}

/** Only the Base64 payloads can extend the ordinary XML budget. */
internal class RevpPatternWriter(private val patternPng: ((Int) -> ByteArray)?) {
    private val budget = RevpPatternBudget()
    val encodedBytes get() = budget.encodedBytes

    fun write(element: Element, node: LayerNode, index: Int) {
        node.generatorColor?.let { color ->
            element.setAttribute("color_argb", color.toUInt().toString())
            return
        }
        val bytes = patternPng?.invoke(index) ?: fail(ProjectIssue.FEATURES)
        if (!budget.tryAdd(bytes.size)) fail(ProjectIssue.LIMIT)
        valid(bytes.revpPatternSize() == node.argument)
        element.setAttribute("color_argb", GENERATOR_WHITE)
        element.setAttribute("pattern_png", Base64.encode(bytes))
    }
}

/** Validate PNG framing and dimensions before allocating pixel planes. The host decodes and checks the projection. */
internal fun ByteArray.revpPatternSize(): Int {
    val input = ByteBuffer.wrap(this)
    valid(size >= 33 && input.long == 0x89504e470d0a1a0auL.toLong())
    valid(input.int == 13 && input.int == 0x49484452) // IHDR
    val width = input.int
    val height = input.int
    valid(width > 0 && height > 0)
    if (width > IMPORT_PATTERN_EDGE || height > IMPORT_PATTERN_EDGE) fail(ProjectIssue.LIMIT)
    val depth = input.get().toInt()
    val type = input.get().toInt()
    supported(depth <= 8)
    valid(when (type) {
        0, 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8
        2, 4, 6 -> depth == 8
        else -> false
    })
    valid(input.get().toInt() == 0 && input.get().toInt() == 0 && input.get().toInt() in 0..1)
    val crc = CRC32()
    crc.update(this, 12, 17)
    valid(input.int == crc.value.toInt())

    var hasPixels = false
    var chunks = 1
    while (input.remaining() >= 12) {
        if (++chunks > 32768) fail(ProjectIssue.LIMIT)
        val length = input.int
        valid(length in 0..(input.remaining() - 8))
        val start = input.position()
        val tag = input.int
        crc.reset()
        crc.update(this, start, length + 4)
        input.position(input.position() + length)
        valid(input.int == crc.value.toInt())
        when (tag) {
            0x49484452 -> fail(ProjectIssue.DAMAGED) // Duplicate IHDR
            0x49444154 -> if (length > 0) hasPixels = true // IDAT
            0x49454e44 -> { // IEND
                valid(hasPixels && length == 0 && !input.hasRemaining())
                return (width shl 16) or height
            }
            0x6163544c, 0x6663544c, 0x66644154 -> fail(ProjectIssue.FEATURES) // APNG
        }
    }
    fail(ProjectIssue.DAMAGED)
}
