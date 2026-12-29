// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D
import java.nio.ByteBuffer
import kotlin.io.encoding.Base64
import kotlin.test.*
import org.w3c.dom.Element

class RevpAdjustmentsTest {
    private fun android(id: Int, parameters: String = "0 0 0 0", lut: ByteArray? = null): Element {
        val params = parameters.split(' ').mapIndexed { i, value -> "p${i + 1}=\"$value\"" }.joinToString(" ")
        val table = if (lut == null) "" else " lut_b64=\"${Base64.encode(lut)}\""
        val text = """<adjustmentlayer filter="reverie-f$id" $params$table/>"""
        return JdkProjectXml.read(text.encodeToByteArray(), "adjustmentlayer")
    }

    private fun write(node: LayerNode): Element {
        val bytes = JdkProjectXml.write("adjustmentlayer") { writeRevpAdjustment(node) }
        return JdkProjectXml.read(bytes, "adjustmentlayer")
    }

    private fun node(filter: LayerAdjustment, values: List<Int> = filter.defaults) = LayerNode(
        LayerKind.Adjustment, argument = filter.encode(values), mapping = LayerMapping.defaultFor(filter),
    )

    @Test fun allAndroidFiltersPreserveTypeAndControlsAtBothEndsOfEverySlider() {
        assertEquals((0..35).toSet(), LayerAdjustment.entries.map { it.id }.toSet())
        for (filter in LayerAdjustment.entries) {
            val samples = listOf(filter.defaults, filter.ranges.map { it.first }, filter.ranges.map { it.last })
            for (values in samples) {
                val layer = node(filter, values)
                val xml = write(layer)
                assertTrue(xml.onlyAttributes(revpAdjustmentAttributes))
                assertEquals("reverie-f${filter.id}", xml.getAttribute("filter"))
                assertEquals(filter.needsMapping, xml.hasAttribute("lut_b64"))
                assertEquals(layer, xml.readRevpAdjustment(), filter.name)
            }
        }
    }

    @Test fun androidKernelOrderAndUnitsAreIndependentOfSliderOrder() {
        fun check(filter: LayerAdjustment, raw: String, vararg expected: Int) {
            val layer = node(filter, expected.toList())
            assertEquals(layer, android(filter.id, raw).readRevpAdjustment(), raw)
            val xml = write(layer)
            for ((i, value) in raw.split(' ').withIndex()) {
                assertEquals(value.toFloat(), xml.getAttribute("p${i + 1}").toFloat(), raw)
            }
        }
        check(LayerAdjustment.Hsv, "-145 1.200000048 0.8 1.7", -145, 60, 40, 85)
        check(LayerAdjustment.Hsl, "35 0.7 1.3 1.2", 35, 35, 65, 60)
        check(LayerAdjustment.Bloom, "63 18 1.5 0", 15, 18, 63)
        check(LayerAdjustment.DropShadow, "325 15 26 0.6000000238", 26, 15, 325, 60)
        check(LayerAdjustment.RadialBlur, "15 0.5 0.5 0", 15)
        check(LayerAdjustment.Exposure, "-1.3 1.1273 0 0", -13, 11273)
        check(LayerAdjustment.Levels, "11 245 0.9781 0", 11, 245, 9781)
        check(LayerAdjustment.Sharpen, "4.2 0 0 0", 42)
        check(LayerAdjustment.Emboss, "5.7 135 1 0", 57, 135, 1)
        check(LayerAdjustment.Edges, "0.7 2 0 0", 7, 2)
        check(LayerAdjustment.EdgeGlow, "3.1 9 3 0", 31, 9, 3)
        for ((index, rgb) in listOf(16777215, 0, 65280, 255).withIndex()) {
            check(LayerAdjustment.ColorToAlpha, "$rgb 47 15 0", 47, 15, index)
        }
    }

    @Test fun curvesKeepTheThreePlanarChannelsAndFourBigEndianControlLists() {
        val table = ByteArray(768) { i -> if (i < 256) (255 - i).toByte() else i.toByte() }
        val identity = listOf(Point2D(0f, 0f), Point2D(255f, 255f))
        val inverted = listOf(Point2D(0f, 255f), Point2D(255f, 0f))
        val curves = LayerMapping.Curves(listOf(identity, inverted, identity, identity))
        val payload = ByteBuffer.allocate(768 + 4 + 4 * 20).put(table).putInt(0x52564c31)
        for (points in curves.channels) {
            payload.putInt(2)
            for (p in points) payload.putFloat(p.x).putFloat(p.y)
        }
        val layer = android(13, lut = payload.array()).readRevpAdjustment()
        assertEquals(curves, layer.mapping)
        assertContentEquals(payload.array(), Base64.decode(write(layer).getAttribute("lut_b64")))
        val legacy = android(13, lut = table).readRevpAdjustment()
        assertContentEquals(curves.table(), assertNotNull(legacy.mapping).table())
        assertEquals(legacy, write(legacy).readRevpAdjustment())
    }

    @Test fun denseCurveControlsFitTheLimitAndSwitchingToAScalarRemovesTheOldTable() {
        val channels = List(4) { channel ->
            List(256) { Point2D(it.toFloat(), ((it + channel) % 256).toFloat()) }
        }
        val curves = node(LayerAdjustment.Curves).copy(mapping = LayerMapping.Curves(channels))
        val xml = write(curves)
        assertEquals(curves, xml.readRevpAdjustment())
        val shadow = node(LayerAdjustment.DropShadow)
        xml.writeRevpAdjustment(shadow)
        assertFalse(xml.hasAttribute("lut_b64"))
        assertEquals(shadow, xml.readRevpAdjustment())
    }

    @Test fun reversedGradientReadsAndroidAppendOrderAndWritesAnEditableLittleEndianRamp() {
        val table = ByteArray(1024) { i ->
            when (i % 4) {
                0 -> 0x78
                1 -> 0x56
                2 -> 0x34
                else -> (255 - i / 4).toByte()
            }
        }
        val start = GradientColorStop(0f, 0x00345678)
        val middle = GradientColorStop(.4f, 0x66345678)
        val end = GradientColorStop(1f, 0xff345678.toInt())
        fun androidLut(vararg stops: GradientColorStop): ByteArray {
            val bytes = ByteBuffer.allocate(1024 + 12 + 8 * stops.size)
                .put(table).putInt(0x52564c31).putInt(1).putInt(stops.size)
            for (stop in stops) bytes.putFloat(stop.position).putInt(stop.colorArgb)
            return bytes.array()
        }
        val layer = android(30, lut = androidLut(start, end, middle)).readRevpAdjustment()
        val gradient = LayerMapping.Gradient(listOf(start, middle, end), reverse = true)
        assertEquals(gradient, layer.mapping)
        assertContentEquals(androidLut(start, middle, end), Base64.decode(write(layer).getAttribute("lut_b64")))
        val legacy = android(30, lut = table).readRevpAdjustment()
        assertContentEquals(gradient.table(), assertNotNull(legacy.mapping).table())
    }

    @Test fun unknownFiltersUnrepresentableSlidersAndHiddenArgumentsNeverSilentlyChange() {
        for (xml in listOf(
            android(36), android(2, "12.5 0 0 0"), android(0, "0 1.01 1 1"),
            android(14, "200 90 1 0"), android(19, "30 12 10 0.6123"), android(22, "12 0.4 0.5 0"),
            android(29, "12345 15 10 0"), android(4, "1 0 0 7"), android(6, "NaN 0 0 0"),
            android(6, "100 0 0 0", byteArrayOf(1)), android(2, "10 0 0 0").apply { removeAttribute("p2") },
        )) assertFailsWith<ProjectFormatException> { xml.readRevpAdjustment() }
    }

    @Test fun missingTruncatedOversizedAndContradictoryTablesAreRejected() {
        val payload = Base64.decode(write(node(LayerAdjustment.Curves)).getAttribute("lut_b64"))
        for (xml in listOf(
            android(13), android(30, lut = ByteArray(1023)), android(13, lut = payload.copyOf(payload.size - 4)),
            android(13, lut = payload.copyOf().apply { this[1] = 42 }),
            android(13, lut = payload.copyOf().apply { this[768] = 0 }),
            android(13, lut = payload + ByteArray(4)), android(30, lut = ByteArray(12_000)),
            android(30).apply { setAttribute("lut_b64", "invalid!!") },
        )) assertFailsWith<ProjectFormatException> { xml.readRevpAdjustment() }
    }
}
