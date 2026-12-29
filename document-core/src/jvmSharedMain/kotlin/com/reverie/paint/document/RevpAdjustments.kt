// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Element

internal val revpAdjustmentAttributes = setOf("filter", "p1", "p2", "p3", "p4", "lut_b64")

// Android's adjustParamsOf writes the kernel arguments, not the sliders in display order.
private val keyColors = listOf(0xffffff, 0x000000, 0x00ff00, 0x0000ff)

private fun LayerAdjustment.slot(index: Int): Int = when (this) {
    LayerAdjustment.Bloom, LayerAdjustment.DropShadow -> if (index < 3) 2 - index else index
    LayerAdjustment.ColorToAlpha -> (index + 1) % 3
    else -> index
}

private fun LayerAdjustment.units(index: Int) =
    if (this == LayerAdjustment.DropShadow && index == 3) 100 else stepsPerUnit(index)

private fun LayerAdjustment.parameters(values: List<Int>): DoubleArray {
    val result = DoubleArray(4)
    if (this == LayerAdjustment.RadialBlur) {
        result[1] = .5
        result[2] = .5
    }
    for (i in values.indices) {
        result[slot(i)] = if (this == LayerAdjustment.ColorToAlpha && i == 2) {
            keyColors[values[i]].toDouble()
        } else values[i].toDouble() / units(i)
    }
    return result
}

internal fun Element.readRevpAdjustment(): LayerNode {
    val name = getAttribute("filter")
    valid(name.isNotEmpty())
    val filter = LayerAdjustment.entries.firstOrNull { name == "reverie-f${it.id}" } ?: fail(ProjectIssue.FEATURES)
    val parameters = DoubleArray(4) { index ->
        val text = getAttribute("p${index + 1}")
        valid(text.length in 1..32 && text.all { it in "0123456789.+-eE" })
        text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail(ProjectIssue.DAMAGED)
    }
    val values = filter.ranges.indices.map { i ->
        val raw = parameters[filter.slot(i)]
        val value = if (filter == LayerAdjustment.ColorToAlpha && i == 2) {
            keyColors.indexOf(raw.toInt())
        } else (raw * filter.units(i)).roundToInt()
        supported(value in filter.ranges[i])
        value
    }
    // Qt serializes Android Float sliders as doubles with ten significant digits. Allow that
    // spelling of the same Float, but never round an unsupported parameter to a nearby slider.
    val canonical = filter.parameters(values)
    for (i in canonical.indices) {
        val expected = canonical[i]
        val actual = parameters[i]
        supported(actual == expected || (expected % 1.0 != 0.0 && actual.toFloat() == expected.toFloat()))
    }
    valid(filter != LayerAdjustment.Levels || values[0] < values[1])
    val mapping = if (filter.needsMapping) {
        filter.readLut(getAttribute("lut_b64"))
    } else {
        supported(!hasAttribute("lut_b64"))
        null
    }
    return LayerNode(LayerKind.Adjustment, argument = filter.encode(values), mapping = mapping)
}

internal fun Element.writeRevpAdjustment(node: LayerNode) {
    valid(node.adjustment)
    val filter = LayerAdjustment.decode(node.argument) ?: fail(ProjectIssue.FEATURES)
    valid(node.mapping?.filter == filter.takeIf { it.needsMapping })
    setAttribute("filter", "reverie-f${filter.id}")
    filter.parameters(filter.values(node.argument)).forEachIndexed { index, value ->
        setAttribute("p${index + 1}", value.toString())
    }
    val mapping = node.mapping
    if (mapping == null) removeAttribute("lut_b64")
    else setAttribute("lut_b64", Base64.encode(mapping.writeLut()))
}

// AdjustmentLutEditor stores a renderable prefix followed by big-endian RVL1 control words.
// Curves use three planar RGB channels. The gradient prefix alone uses little-endian ARGB.
private const val RVL1 = 0x52564c31
private const val CURVE_BYTES = 768
private const val GRADIENT_BYTES = 1024
private const val MAX_LUT_BYTES = CURVE_BYTES + 4 + LayerMapping.MAX_WORDS * 4

private fun LayerMapping.renderBytes(): ByteArray {
    val colors = table()
    return when (this) {
        is LayerMapping.Curves -> ByteArray(CURVE_BYTES) { i ->
            (colors[i % 256] ushr (16 - (i / 256) * 8)).toByte()
        }
        is LayerMapping.Gradient -> ByteArray(GRADIENT_BYTES) { i ->
            (colors[i / 4] ushr ((i % 4) * 8)).toByte()
        }
    }
}

private fun LayerMapping.writeLut(): ByteArray {
    val prefix = renderBytes()
    val words = controls()
    val length = prefix.size + 4 + words.size * 4 + if (this is LayerMapping.Gradient) 4 else 0
    val output = ByteBuffer.allocate(length).put(prefix).putInt(RVL1)
    if (this is LayerMapping.Gradient) {
        output.putInt(if (reverse) 1 else 0).putInt(stops.size)
        output.asIntBuffer().put(words, 1, words.size - 1)
    } else {
        output.asIntBuffer().put(words)
    }
    return output.array()
}

private fun LayerAdjustment.readLut(encoded: String): LayerMapping {
    if (encoded.length > (MAX_LUT_BYTES + 2) / 3 * 4) fail(ProjectIssue.LIMIT)
    val bytes = try {
        Base64.decode(encoded)
    } catch (_: IllegalArgumentException) {
        fail(ProjectIssue.DAMAGED)
    }
    val size = if (this == LayerAdjustment.Curves) CURVE_BYTES else GRADIENT_BYTES
    valid(bytes.size >= size)
    if (bytes.size == size) return legacyMapping(bytes)
    valid(bytes.size >= size + 4 && bytes.size % 4 == 0)
    val input = ByteBuffer.wrap(bytes, size, bytes.size - size)
    supported(input.int == RVL1)
    // Android appends new handles and sorts them only when rendering. Reorder the handles
    // by position for the desktop editor, then verify the original table before accepting it.
    fun count(limit: Int): Int {
        valid(input.remaining() >= 4)
        val count = input.int
        valid(count in 1..input.remaining() / 8)
        supported(count in 2..limit)
        return count
    }
    val mapping = if (this == LayerAdjustment.GradientMap) {
        valid(input.remaining() >= 4)
        val reverse = input.int
        valid(reverse in 0..1)
        val stops = List(count(EditableGradient.MAX_STOPS)) {
            GradientColorStop(input.float, input.int)
        }.sortedBy { it.position }
        supported(EditableGradient.validStops(stops))
        LayerMapping.Gradient(stops, reverse == 1)
    } else {
        val channels = List(4) {
            List(count(LayerMapping.MAX_POINTS)) { Point2D(input.float, input.float) }.sortedBy { it.x }
        }
        try {
            LayerMapping.Curves(channels)
        } catch (_: IllegalArgumentException) {
            fail(ProjectIssue.FEATURES)
        }
    }
    valid(!input.hasRemaining())
    // Desktop regenerates the table after load. A stale trailer must not silently change a picture.
    supported(mapping.renderBytes().contentEquals(bytes.copyOf(size)))
    return mapping
}

/** Older projects only have samples. Accept a reconstruction only if it reproduces every byte. */
private fun LayerAdjustment.legacyMapping(bytes: ByteArray): LayerMapping {
    if (this == LayerAdjustment.Curves) {
        val identity = LayerMapping.Curves().channels.first()
        val channels = List(3) { channel ->
            val offset = channel * 256
            if ((0..255).all { bytes[offset + it] == it.toByte() }) identity
            else List(256) { Point2D(it.toFloat(), (bytes[offset + it].toInt() and 255).toFloat()) }
        }
        val curves = if (channels[0] == channels[1] && channels[1] == channels[2]) {
            LayerMapping.Curves(listOf(channels[0], identity, identity, identity))
        } else LayerMapping.Curves(listOf(identity) + channels)
        supported(curves.renderBytes().contentEquals(bytes))
        return curves
    }
    val colors = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    fun stop(i: Int) = GradientColorStop(i / 255f, colors[i])
    val stops = mutableListOf(stop(0), stop(255))
    while (true) {
        val ramp = LayerMapping.Gradient(stops.toList())
        val rendered = ramp.renderBytes()
        if (rendered.contentEquals(bytes)) return ramp
        supported(stops.size < EditableGradient.MAX_STOPS)
        val worst = bytes.indices.maxBy { abs((bytes[it].toInt() and 255) - (rendered[it].toInt() and 255)) }
        val point = stop(worst / 4)
        val index = stops.indexOfFirst { it.position > point.position }
        supported(index > 0 && stops[index - 1].position < point.position)
        stops.add(index, point)
    }
}
