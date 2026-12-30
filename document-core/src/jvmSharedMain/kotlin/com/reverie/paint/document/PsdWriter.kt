// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.charset.CharacterCodingException

private const val ACTIVE_RESOURCE_BYTES = 14L // 12-byte resource header and two-byte active index.
private const val RESOLUTION_RESOURCE_BYTES = 28L // Header and two 8-byte ResolutionInfo entries.
private const val MAX_PSD_BYTES = 384L * 1024 * 1024

/**
 * Write a bottom-first PSD v1 RGB8 stack with raw channel data. The caller owns the stream and
 * supplies straight ARGB for one full canvas at a time. Pixel callbacks must fill the same reusable
 * buffer completely or throw. A partial output must never become an editable document.
 */
fun writePsd(
    stream: OutputStream,
    limits: RasterLimits,
    document: RasterDocument,
    readLayer: (index: Int, pixels: IntArray) -> Unit,
    render: (pixels: IntArray) -> Unit,
    dpi: Int? = null,
    readMask: ((index: Int, pixels: IntArray) -> Unit)? = null,
) {
    limits.validate(document)
    supported(document.selections.isEmpty() && document.layers.any { it.node.paint })
    supported(document.layers.all {
        !it.isReference && (!it.node.hasMask || readMask != null) &&
            LayerBlend.fromId(it.blendMode)?.canWritePsd(it.node, it.colorLabel, it.opacity) == true
    })
    if (dpi != null && dpi !in MIN_CANVAS_DPI..MAX_CANVAS_DPI) fail(ProjectIssue.LIMIT)
    val count = document.layers.size + document.layers.count { it.node.group }
    if (maxOf(document.width, document.height) > 30000 || count > Short.MAX_VALUE) fail(ProjectIssue.LIMIT)
    val area = document.width * document.height
    val planeBytes = area + 2L // Each layer plane starts with its own compression word.
    val headers = document.psdHeaders()
    val infoBytes = 2L + headers.sumOf { it.byteSize(planeBytes) }
    val padding = ((4L - infoBytes % 4) % 4).toInt()
    val maskBytes = 4 + infoBytes + padding + 4 // Layer info with length, then empty global mask.
    val resourceBytes = ACTIVE_RESOURCE_BYTES + if (dpi == null) 0L else RESOLUTION_RESOURCE_BYTES
    val total = 26 + 4 + 4 + resourceBytes + 4 + maskBytes + 2 + area * 4L
    if (total > MAX_PSD_BYTES || area * 4L > Runtime.getRuntime().maxMemory() / 2) fail(ProjectIssue.LIMIT)

    val out = DataOutputStream(stream)
    out.writeBytes("8BPS")
    out.writeShort(1)
    out.write(ByteArray(6))
    out.writeShort(4)
    out.writeInt(document.height)
    out.writeInt(document.width)
    out.writeShort(8)
    out.writeShort(3)
    out.writeInt(0) // RGB has no color mode data.

    out.writeInt(resourceBytes.toInt())
    if (dpi != null) {
        out.writeBytes("8BIM")
        out.writeShort(1005)
        out.writeShort(0)
        out.writeInt(16)
        repeat(2) {
            out.writeInt(dpi shl 16)
            out.writeShort(1) // Pixels per inch.
            out.writeShort(1) // Display size in inches.
        }
    }
    out.writeBytes("8BIM")
    out.writeShort(1024)
    out.writeShort(0)
    out.writeInt(2)
    out.writeShort(headers.indexOfFirst { it.index == document.active })
    out.writeInt(maskBytes.toInt())
    out.writeInt((infoBytes + padding).toInt())
    out.writeShort(-count) // Fourth merged channel is transparency.
    for (header in headers) header.write(out, document.width, document.height, planeBytes.toInt())

    val pixels = IntArray(area)
    val buffer = ByteArray(minOf(area, 64 * 1024))
    for (header in headers) {
        if (header.divider != 0) {
            repeat(4) { out.writeShort(0) } // Empty RGBA on both markers, even for a masked folder.
        } else {
            readLayer(header.index, pixels)
            for (shift in 24 downTo 0 step 8) {
                out.writeShort(0)
                out.writePlane(pixels, buffer, shift, matte = false)
            }
        }
        if (header.layer.node.hasMask) {
            checkNotNull(readMask)(header.index, pixels)
            out.writeShort(0)
            out.writePlane(pixels, buffer, 0, matte = false, coverage = true)
        }
    }
    repeat(padding) { out.writeByte(0) }
    out.writeInt(0)
    render(pixels)
    out.writeShort(0) // A single compression word covers all four merged planes.
    for (shift in 16 downTo 0 step 8) out.writePlane(pixels, buffer, shift, matte = true)
    out.writePlane(pixels, buffer, 24, matte = false)
}

/** Bottom-first records wrap each group's children in a bounding divider and the folder itself. */
private fun RasterDocument.psdHeaders(): List<PsdLayerHeader> {
    val reversed = mutableListOf<PsdLayerHeader>()
    var index = layers.lastIndex
    fun collect(depth: Int) {
        while (index >= 0 && layers[index].node.depth == depth) {
            val layer = layers[index]
            reversed += PsdLayerHeader(layer, index--, if (layer.node.group) 1 else 0)
            if (layer.node.group) {
                collect(depth + 1)
                reversed += PsdLayerHeader(RasterLayer("</Layer group>", true, 255), -1, 3)
            }
        }
    }
    collect(0)
    valid(index == -1)
    return reversed.asReversed()
}

private class PsdLayerHeader(val layer: RasterLayer, val index: Int, val divider: Int) {
    private val blend = LayerBlend.fromId(layer.blendMode)?.psd ?: fail(ProjectIssue.FEATURES)
    private val legacyName: ByteArray
    private val legacyBytes: Int
    private val unicodeBytes: Int
    private val extraBytes: Int
    private val label = psdColorLabel(layer.colorLabel) ?: fail(ProjectIssue.FEATURES)

    fun byteSize(planeBytes: Long): Long {
        val rgba = 4 * (6L + if (divider == 0) planeBytes else 2L)
        val mask = if (layer.node.hasMask) 6L + planeBytes else 0L
        return 34L + extraBytes + rgba + mask
    }

    init {
        val name = layer.name
        if (name.length > 32767) fail(ProjectIssue.LIMIT)
        supported(name.none { it.code >= 0xfffe || it.code < 32 && it != '\t' && it != '\r' && it != '\n' })
        val utf8 = try {
            name.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            fail(ProjectIssue.DAMAGED)
        }
        // Truncate only the legacy name. The Unicode block stores every UTF-16 code unit.
        var n = minOf(utf8.size, 255)
        while (n < utf8.size && utf8[n].toInt() and 0xc0 == 0x80) n--
        legacyName = utf8.copyOf(n)
        legacyBytes = (n + 1 + 3) and -4
        unicodeBytes = (4 + name.length * 2 + 3) and -4
        extraBytes = 8 + legacyBytes + 12 + unicodeBytes + 16 +
            (if (layer.node.hasMask) 20 else 0) + (if (label != 0) 20 else 0) +
            (if (divider == 0) 0 else if (divider == 3) 16 else 24)
        if (extraBytes > 64 * 1024) fail(ProjectIssue.LIMIT)
    }

    fun write(out: DataOutputStream, width: Int, height: Int, planeBytes: Int) = with(out) {
        writeInt(0)
        writeInt(0)
        writeInt(if (divider == 0) height else 0)
        writeInt(if (divider == 0) width else 0)
        writeShort(if (layer.node.hasMask) 5 else 4)
        for (id in -1..2) {
            writeShort(id)
            writeInt(if (divider == 0) planeBytes else 2)
        }
        if (layer.node.hasMask) {
            writeShort(-2)
            writeInt(planeBytes)
        }
        writeBytes("8BIM")
        writeBytes(blend)
        writeByte(layer.opacity)
        writeByte(0)
        val alphaLock = if (layer.alphaLocked) 1 else 0
        writeByte(alphaLock or if (layer.visible) 0 else 2)
        writeByte(0)
        writeInt(extraBytes)
        if (layer.node.hasMask) {
            writeInt(20)
            writeInt(0)
            writeInt(0)
            writeInt(height)
            writeInt(width)
            writeByte(if (layer.node.maskDefaultBlack) 0 else 255)
            writeByte(if (layer.node.maskEnabled == true) 0 else 2)
            writeShort(0)
        } else writeInt(0)
        writeInt(0) // Default blending ranges.
        writeByte(legacyName.size)
        write(legacyName)
        repeat(legacyBytes - legacyName.size - 1) { writeByte(0) }

        writeBytes("8BIMluni")
        writeInt(unicodeBytes)
        writeInt(layer.name.length)
        writeChars(layer.name)
        repeat(unicodeBytes - 4 - layer.name.length * 2) { writeByte(0) }

        if (divider != 0) {
            writeBytes("8BIMlsct")
            writeInt(if (divider == 3) 4 else 12)
            writeInt(divider)
            if (divider != 3) {
                writeBytes("8BIM")
                // Photoshop uses the folder divider's key for pass-through, leaving the record normal.
                writeBytes(if (layer.node.passThrough) "pass" else blend)
            }
        }
        if (label != 0) {
            writeBytes("8BIMlclr")
            writeInt(8)
            writeShort(label)
            write(ByteArray(6))
        }
        writeBytes("8BIMlspf")
        writeInt(4)
        writeInt(alphaLock or if (layer.locked) Int.MIN_VALUE else 0)
    }
}

private fun DataOutputStream.writePlane(pixels: IntArray, buffer: ByteArray, shift: Int, matte: Boolean, coverage: Boolean = false) {
    var offset = 0
    while (offset < pixels.size) {
        val length = minOf(buffer.size, pixels.size - offset)
        for (i in 0 until length) {
            val pixel = pixels[offset + i]
            val channel = (pixel ushr shift) and 255
            // Photoshop stores the merged RGB over white even when a separate alpha plane is present.
            if (coverage) supported(pixel == (0xff000000.toInt() or (channel * 0x010101)))
            buffer[i] = if (matte) {
                val alpha = pixel ushr 24
                (255 - alpha + (channel * alpha + 127) / 255).toByte()
            } else channel.toByte()
        }
        write(buffer, 0, length)
        offset += length
    }
}
