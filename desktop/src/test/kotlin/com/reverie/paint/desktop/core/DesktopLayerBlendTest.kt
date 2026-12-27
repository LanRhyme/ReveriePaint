// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerBlend
import com.reverie.paint.document.NodeAction
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopLayerBlendTest {
    private val lower = intArrayOf(0xff4078b8.toInt(), 0x604078b8)
    private val upper = intArrayOf(0xffcf5315.toInt(), 0x8fcf5315.toInt())

    @AfterTest
    fun close() = Core.closeDocument()

    @Test
    fun erasedRgbDoesNotLeakThroughSaiAndTransparentComponentsDoNotRoundTheBackdrop() {
        if (!Core.hasKritaBrushes()) return
        val base = LayerInfo(0, "Base", true, 255)
        val erase = LayerInfo(1, "Cut", true, 255, blendMode = "erase")
        val sai = LayerInfo(2, "Light", true, 255, blendMode = "luminosity_sai")
        val data = arrayOf(intArrayOf(-1, 0x00123456), intArrayOf(-1, 0), intArrayOf(-65536, -65536))
        assertTrue(Core.replaceDocument(2, 1, listOf(base, erase, sai), data, 2))
        val pixels = IntArray(2)
        assertTrue(Core.render(pixels))
        assertContentEquals(data.last(), pixels)
        assertTrue(Core.readLayer(0, pixels))
        assertContentEquals(data.first(), pixels)

        val backdrop = IntArray(128) { it * 0x011c7531 }
        val overlay = IntArray(128) { 0x00b17b9e }
        for (mode in listOf("hue", "saturation", "color", "value")) {
            val layers = listOf(base, erase.copy(blendMode = mode))
            assertTrue(Core.replaceDocument(128, 1, layers, arrayOf(backdrop, overlay), 1))
            val result = IntArray(128)
            assertTrue(Core.render(result))
            assertContentEquals(backdrop, result, mode)
            assertTrue(Core.renderAnimationFrame(1, 0, result, 128, 1))
            assertContentEquals(backdrop, result, mode)
        }
    }

    @Test
    fun availableOperationsPreserveWireSlotsCorrectPixelsAndHistory() {
        // RGB8 reference values for an opaque pair, then a translucent pair at 201/255 opacity.
        val expected = mapOf(
            "erase" to (0x00000000L to 0x354078b8L),
            "burn" to (0xff140000L to 0xa6704a45L),
            "linear_burn" to (0xff100000L to 0xa6704a45L),
            "dodge" to (0xffffb2c9L to 0xa6ae7879L),
            "linear_dodge" to (0xffffcbcdL to 0xa6ae7e79L),
            "add" to (0xffffcbcdL to 0xa6ae7e79L),
            "luminosity_sai" to (0xffffcbcdL to 0xa69c9dc1L),
            "glow" to (0xffe03307L to 0xa6a45847L),
            "soft_light" to (0xff68628dL to 0xa686626aL),
            "vivid_light" to (0xffaa3000L to 0xa6975645L),
            "pin_light" to (0xff9f782aL to 0xa6956850L),
            "linear light" to (0xffdf1f00L to 0xa6a45145L),
            "subtract" to (0xff0025a3L to 0xa66c536fL),
            "divide" to (0xff4fffffL to 0xa6808c87L),
            "hue" to (0xffab5b33L to 0xa6986153L),
            "saturation" to (0xff267de0L to 0xa6756a7eL),
            "color" to (0xffcd5113L to 0xa6a05f4aL),
            "value" to (0xff578fcfL to 0xa6836f7bL),
        )
        assertEquals(9, LayerBlend.portable.size)
        assertEquals(expected.keys.toList(), LayerBlend.entries.drop(9).map { it.id })
        val layers = listOf(LayerInfo(0, "Base", true, 255), LayerInfo(1, "Paint", true, 255))
        val data = arrayOf(lower, upper)
        assertTrue(Core.replaceDocument(2, 1, layers, data, 1))
        for ((mode, colors) in expected) {
            val before = Core.info()
            if (!Core.hasKritaBrushes()) {
                assertFalse(mode in Core.BLEND_MODES)
                assertFalse(Core.setLayerBlendMode(1, mode))
                val unsupported = listOf(layers[0], layers[1].copy(blendMode = mode))
                assertFalse(Core.replaceDocument(2, 1, unsupported, data, 1))
                assertEquals(before, Core.info())
                continue
            }
            assertTrue(mode in Core.BLEND_MODES)
            assertTrue(Core.setLayerBlendMode(1, mode))
            assertEquals(mode, Core.info().layers[1].blendMode)
            assertEquals(colors.first.toInt(), Core.pick(0, 0), mode)
            assertTrue(Core.undo())
            assertEquals(before.layers, Core.info().layers)
            assertTrue(Core.redo())
            assertTrue(Core.setLayerOpacity(1, 201))
            assertEquals(colors.second.toInt(), Core.pick(1, 0), mode)
            // A white mask routes rendering through the same sampler used by live strokes and previews.
            val graph = IntArray(2).also { assertTrue(Core.render(it)) }
            assertTrue(Core.editNode(1, NodeAction.AddMask))
            assertContentEquals(graph, IntArray(2).also { assertTrue(Core.render(it)) }, mode)
            assertTrue(Core.editNode(1, NodeAction.RemoveMask))
            assertTrue(Core.setLayerOpacity(1, 255))
        }
        assertContentEquals(upper, IntArray(2).also { assertTrue(Core.readLayer(1, it)) })
        assertContentEquals(lower, IntArray(2).also { assertTrue(Core.readLayer(0, it)) })
    }
}
