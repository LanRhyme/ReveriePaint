// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.io.encoding.Base64
import org.w3c.dom.Element

internal const val GENERATOR_TAG = "generatorlayer"
internal val revpPatternAttributes = setOf("pattern_png", "color_argb")
private const val GENERATOR_WHITE = "4294967295"

internal fun Element.readRevpPattern(): ByteArray {
    // A solid generator has no pattern_png. Converting it to a marked paintlayer would change its behavior.
    supported(hasAttribute("pattern_png"))
    valid(getAttribute("color_argb") == GENERATOR_WHITE)
    val encoded = getAttribute("pattern_png")
    if (encoded.length > MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
    valid(encoded.isNotEmpty() && encoded.length % 4 == 0)
    val bytes = try {
        Base64.decode(encoded)
    } catch (_: IllegalArgumentException) {
        fail(ProjectIssue.DAMAGED)
    }
    valid(Base64.encode(bytes) == encoded)
    return bytes
}

/** Bound the combined tile strings before building the DOM. The final serialized XML has the same size limit. */
internal class RevpPatternWriter(private val patternPng: ((Int) -> ByteArray)?) {
    private var remaining = MAX_MANIFEST_BYTES

    fun write(element: Element, node: LayerNode, index: Int) {
        val bytes = patternPng?.invoke(index) ?: fail(ProjectIssue.FEATURES)
        if (bytes.size > remaining / 4 * 3) fail(ProjectIssue.LIMIT)
        valid(bytes.revpPatternSize() == node.argument)
        val encoded = Base64.encode(bytes)
        remaining -= encoded.length
        element.setAttribute("color_argb", GENERATOR_WHITE)
        element.setAttribute("pattern_png", encoded)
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
