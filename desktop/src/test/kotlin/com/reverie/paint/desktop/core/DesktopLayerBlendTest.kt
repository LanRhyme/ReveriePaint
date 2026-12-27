// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAlpha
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
    fun channelEndpointsAndRgb8ComponentRoundingMatchTheKritaKernels() {
        val base = LayerInfo(0, "Base", true, 255)
        val paint = LayerInfo(1, "Ink", true, 255)
        val data = arrayOf(
            intArrayOf(0xff000000.toInt(), -1, 0xffff0080.toInt(), 0x2e61b64d, 0),
            intArrayOf(-1, 0xff000000.toInt(), 0xff007fff.toInt(), 0x7ce05498, 0xd0527ef4.toInt()),
        )
        // First three pairs are fully opaque, the final two use 117/255 layer opacity.
        fun argb(vararg colors: Long) = IntArray(colors.size) { colors[it].toInt() }
        val cases = mapOf(
            "burn" to argb(0xff000000, 0xffffffff, 0xffff0080, 0x5d9f706b, 0x5f527ef4),
            "dodge" to argb(0xff000000, 0xffffffff, 0xffff00ff, 0x5db28981, 0x5f527ef4),
            "luminosity_sai" to argb(0xffffffff, 0xffffffff, 0xffff7fff, 0x5d93c96f, 0x5f1f2f5b),
            "vivid_light" to argb(0xff000000, 0xffffffff, 0xffff00ff, 0x5db27e76, 0x5f527ef4),
            "divide" to argb(0xff000000, 0xffffffff, 0xffff0080, 0x5da28979, 0x5f527ef4),
            "hue" to argb(0xff000000, 0xffffffff, 0xff006fe0, 0x5daf797b, 0x5f537ef4),
            "saturation" to argb(0xff000000, 0xffffffff, 0xffff0080, 0x5d9f8470, 0x5f537ef4),
            "color" to argb(0xff000000, 0xffffffff, 0xff006fe0, 0x5daf797e, 0x5f537ef4),
            "value" to argb(0xffffffff, 0xff000000, 0xffff0080, 0x5da78679, 0x5f537ef4),
        )
        for ((mode, expected) in cases) {
            assertTrue(Core.replaceDocument(5, 1, listOf(base, paint.copy(blendMode = mode)), data, 1))
            val actual = IntArray(5) { Core.pick(it, 0) }
            assertTrue(Core.setLayerOpacity(1, 117))
            for (i in 3..4) actual[i] = Core.pick(i, 0)
            assertContentEquals(expected, actual, mode)
            assertTrue(Core.editNode(1, NodeAction.SetAlpha, LayerAlpha.Inherit.code))
            assertEquals(0x2e, Core.pick(3, 0) ushr 24)
            assertEquals(0, Core.pick(4, 0))
        }
        val before = Core.info()
        assertFalse(Core.replaceDocument(5, 1, listOf(base, paint.copy(blendMode = "luminosity")), data, 1))
        assertEquals(before, Core.info())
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
        assertEquals(LayerBlend.entries, LayerBlend.portable)
        assertEquals(expected.keys.toList(), LayerBlend.entries.drop(9).map { it.id })
        val layers = listOf(LayerInfo(0, "Base", true, 255), LayerInfo(1, "Paint", true, 255))
        val data = arrayOf(lower, upper)
        assertTrue(Core.replaceDocument(2, 1, layers, data, 1))
        for ((mode, colors) in expected) {
            val before = Core.info()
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
