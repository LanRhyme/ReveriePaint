// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.loadInitialBrush
import com.reverie.paint.model.InitialBrush
import kotlin.test.*

class KritaBrushTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun start(kind: Int, ratio: Float = 1f, erase: Boolean = false, angle: Float = 0f) =
        Core.beginKritaStroke(32f, 32f, 1f, -1, 40f, kind, ratio, .8f, .12f, angle, erase, floatArrayOf())

    @Test
    fun capabilityMatchesPackageAndInvalidMasksDoNotStartAStroke() {
        assertEquals(System.getProperty("reverie.test.krita").toBoolean(), Core.hasKritaBrushes())
        assertTrue(Core.newDocument(64, 64, 0))
        assertFalse(start(-1))
        assertFalse(start(3))
        assertFalse(start(0, Float.NaN))
        if (!Core.hasKritaBrushes()) assertFalse(start(0))
        assertFalse(Core.info().canUndo)
    }

    @Test
    fun masksRenderThroughTheSamePreviewHistoryAndEraser() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(64, 64, 0))
        fun alpha(x: Int, y: Int) = Core.pick(x, y) ushr 24
        for (shape in 0..2) {
            assertTrue(start(shape))
            assertTrue(Core.endStroke())
            assertTrue(alpha(32, 32) > 245)
            assertEquals(0, alpha(8, 8))
            assertEquals(shape == 1, alpha(47, 47) > 0)
            assertTrue(Core.undo())
            assertEquals(0, alpha(32, 32))
        }
        assertTrue(start(0, .25f, angle = 90f))
        assertTrue(Core.endStroke())
        assertEquals(0, alpha(43, 32))
        assertTrue(alpha(32, 43) > 0)
        assertTrue(start(1, erase = true))
        assertTrue(Core.endStroke())
        assertEquals(0, alpha(32, 32))
        assertTrue(Core.undo())
        assertTrue(alpha(32, 32) > 245)
        assertTrue(start(1))
        Core.cancelStroke()
        assertEquals(0, alpha(43, 32))
    }

    private fun draw(erase: Boolean = false, copies: FloatArray = floatArrayOf()) =
        Core.beginPresetStroke(30f, 32f, 1f, 0xff1888cc.toInt(), 24f, 1f, 0f, .15f, erase, copies)

    @Test
    fun maskingPresetRespectsSelectionAndAlphaLockAcrossCancelUndoAndRedo() {
        if (!Core.hasKritaBrushes()) return
        val source = IntArray(128 * 64) { if (it % 128 < 65) 0x802055b0.toInt() else 0 }
        assertTrue(Core.replaceDocument(128, 64, listOf(LayerInfo(1, "Ink", true, 255)), arrayOf(source), 0))
        assertNotNull(Core.loadKritaPreset("j)_WaterC_Basic_Lines-Dry.kpp"))
        assertEquals("mask=1", assertNotNull(Core.presetDynamics()).substringBefore('\n'))
        assertTrue(Core.setSelection(30, 14, 65, 36))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertFalse(draw(erase = true))
        val before = Core.info()
        fun stroke() {
            assertTrue(draw())
            assertFalse(Core.setPresetDynamics("mask=0"))
            assertTrue(Core.moveStroke(floatArrayOf(55f, 32f, .8f, 95f, 32f, 1f), 2))
        }
        fun read() = IntArray(source.size).also { assertTrue(Core.readLayer(0, it)) }
        stroke()
        Core.cancelStroke()
        assertContentEquals(source, read())
        assertEquals(before, Core.info())
        stroke()
        assertTrue(Core.endStroke())
        val masked = read()
        assertFalse(source.contentEquals(masked))
        assertTrue(masked.indices.all { (masked[it] ushr 24) == (source[it] ushr 24) })
        assertTrue(masked.indices.all { it % 128 in 30..94 && it / 128 in 14..49 || masked[it] == source[it] })
        assertTrue(Core.undo())
        assertContentEquals(source, read())
        assertTrue(Core.redo())
        assertContentEquals(masked, read())
        assertTrue(Core.undo())
        assertTrue(Core.setPresetDynamics("mask=0"))
        stroke()
        assertTrue(Core.endStroke())
        fun coverage(pixels: IntArray) = pixels.indices.count { pixels[it] != source[it] }
        assertTrue(coverage(read()) > coverage(masked))
    }

    @Test
    fun initialBrushUsesAndroidPriorityAndReadsThePresetSize() {
        assertNull(loadInitialBrush(emptyList()))
        if (!Core.hasKritaBrushes()) return
        val primary = InitialBrush.PRIMARY + ".kpp"
        val second = InitialBrush.SECONDARY + ".kpp"
        val initial = assertNotNull(loadInitialBrush(listOf(second, primary)))
        assertEquals(primary, initial.preset.filename)
        assertEquals(40f, initial.defaults.size)
        assertEquals(second, loadInitialBrush(listOf(second))?.preset?.filename)
    }

    @Test
    fun normalKritaPresetRespectsDocumentPigmentMixingAndUndo() {
        if (!Core.hasKritaBrushes()) return
        val yellow = 0xffffff00.toInt()
        assertTrue(Core.newDocument(64, 64, 0))
        assertTrue(Core.fill(0, 0, yellow))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        fun dab(pigment: Boolean): Int {
            assertTrue(Core.setPigmentMixing(pigment))
            assertTrue(Core.beginPresetStroke(
                32f, 32f, 1f, 0x800000ff.toInt(), 24f, 1f, 0f, .15f, false, floatArrayOf(),
            ))
            assertTrue(Core.endStroke())
            val color = Core.pick(32, 32)
            assertTrue(Core.undo())
            assertEquals(yellow, Core.pick(32, 32))
            return color
        }
        val linear = dab(false)
        val mixed = dab(true)
        assertNotEquals(linear, mixed)
        assertTrue((mixed ushr 8 and 255) > (mixed ushr 16 and 255))
        assertEquals(linear, dab(false))
    }

    @Test
    fun pressureCurveChangesTheDabAndMalformedEditsPreserveTheLastValidConfiguration() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset("b)_Basic-5_Size_Opacity.kpp"))
        val original = assertNotNull(Core.presetDynamics())
        assertTrue(original.lines().any { it.startsWith("Size|1|pressure|") })
        fun dab(): Int {
            assertTrue(draw())
            assertTrue(Core.endStroke())
            val pixels = IntArray(128 * 64)
            assertTrue(Core.readLayer(0, pixels))
            assertTrue(Core.undo())
            return pixels.count { it != 0 }
        }
        val fullSize = dab()
        val small = "mask=-1\nSize|1|pressure|1|0,0.2;1,0.2;"
        assertTrue(Core.setPresetDynamics(small))
        assertTrue(Core.setPresetDynamics(small))
        assertFalse(Core.setPresetDynamics("mask=0\nSize|1|pressure|1|0,0;0.8,1;0.3,0;"))
        assertFalse(Core.setPresetDynamics("mask=-1\nOpacity|1|pressure|NaN|0,0;1,1;"))
        assertFalse(Core.setPresetDynamics("mask=-1\nFlow|1|unknown|1|0,0;1,1;"))
        assertFalse(Core.setPresetDynamics("$small\nSize|0|pressure|1|0,0;1,1;"))
        assertTrue(dab() in 1 until fullSize)
        assertEquals(original, Core.presetDynamics())
        assertTrue(Core.setPresetDynamics(""))
        assertEquals(fullSize, dab())
    }

    @Test
    fun bundledPresetsOnlyLoadFromThePrivateResourceLibrary() {
        assertTrue(Core.newDocument(128, 64, 0))
        assertNull(Core.loadKritaPreset("../Basic_circle.kpp"))
        assertNull(Core.loadKritaPreset("missing.kpp"))
        if (!Core.hasKritaBrushes()) {
            assertTrue(Core.presetNames.isEmpty())
            assertNull(Core.loadKritaPreset("Basic_circle.kpp"))
            assertFalse(draw())
            return
        }
        assertTrue(Core.presetNames.size >= 260)
        assertTrue(Core.presetNames.any { it.endsWith(".myb") })
        for (filename in Core.presetNames) {
            val settings = assertNotNull(Core.loadKritaPreset(filename), filename)
            assertEquals(5, settings.size)
            assertTrue(settings.all { it.isFinite() }, filename)
        }
    }

    @Test
    fun everyBundledPaintOpCanDrawAndRoundTripThroughHistory() {
        if (!Core.hasKritaBrushes()) return
        // Smudge and filter presets need more than a blank layer to produce a visible stroke.
        val side = 128
        val source = IntArray(side * side) { index ->
            if ((index % side / 8 + index / side / 8) % 2 == 0) 0xff82db30.toInt() else 0xff2055b0.toInt()
        }
        // Traverse three bands in one continuous stroke. With random scatter and rotation a short
        // pass can miss the textured pigment entirely (notably WaterC Water-Pattern).
        val steps = 60
        val stroke = FloatArray(3 * steps * 3)
        repeat(stroke.size / 3) { i ->
            val across = steps - kotlin.math.abs(i % (2 * steps) - steps)
            stroke[i * 3] = 20f + across * 1.5f
            stroke[i * 3 + 1] = 23f + (i / steps) * 34 + i % 15
            stroke[i * 3 + 2] = .9f
        }
        val painted = IntArray(source.size)
        val restored = IntArray(source.size)
        for (name in Core.presetNames) {
            assertTrue(Core.newDocument(side, side, 0), name)
            assertTrue(Core.importLayer("Ink", source, side, side, 0, 0), name)
            val settings = assertNotNull(Core.loadKritaPreset(name), name)
            assertTrue(
                Core.beginPresetStroke(
                    20f, 23f, 1f, 0xffd15577.toInt(), 32f, 1f, settings[3], settings[4], false, floatArrayOf(),
                ),
                name,
            )
            assertTrue(Core.moveStroke(stroke, stroke.size / 3), name)
            assertTrue(Core.endStroke(), name)
            assertTrue(Core.readLayer(1, painted), name)
            assertFalse(source.contentEquals(painted), name)
            assertTrue(Core.undo() && Core.readLayer(1, restored), name)
            assertContentEquals(source, restored, name)
            assertTrue(Core.redo() && Core.readLayer(1, restored), name)
            assertContentEquals(painted, restored, name)
        }
    }

    @Test
    fun presetPreviewClipsToSelectionAndCancelAndUndoPreservePixels() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        assertNull(Core.loadKritaPreset("missing.kpp"))
        assertTrue(Core.setSelection(30, 10, 60, 40))
        val blank = Core.info()
        assertTrue(draw())
        assertNull(Core.loadKritaPreset("Basic_mix.kpp"))
        assertEquals(0, Core.pick(29, 32))
        assertNotEquals(0, Core.pick(33, 32))
        Core.cancelStroke()
        assertEquals(blank, Core.info())
        assertEquals(0, Core.pick(33, 32))
        assertTrue(draw())
        assertTrue(Core.moveStroke(floatArrayOf(55f, 32f, .8f, 95f, 32f, 1f), 2))
        val preview = IntArray(128 * 64)
        assertTrue(Core.render(preview))
        assertTrue(Core.endStroke())
        val pixels = IntArray(preview.size)
        assertTrue(Core.readLayer(0, pixels))
        assertContentEquals(preview, pixels)
        assertTrue((30 until 90).any { pixels[32 * 128 + it] != 0 })
        assertTrue(pixels.indices.all { it % 128 in 30..89 || pixels[it] == 0 })
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(33, 32))
        assertTrue(Core.redo())
        assertEquals(preview[32 * 128 + 33], Core.pick(33, 32))
        assertTrue(draw(erase = true))
        assertTrue(Core.endStroke())
        assertEquals(0, Core.pick(33, 32))
    }

    @Test
    fun pixelSmudgeAndMyPaintUseRealPaintOpsAndIndependentSymmetryBranches() {
        if (!Core.hasKritaBrushes()) return
        for (name in listOf("Basic_circle.kpp", "Basic_mix.kpp", "d)_Ink_pen_(mypaint).myb")) {
            assertTrue(Core.newDocument(128, 64, 0))
            assertNotNull(Core.loadKritaPreset(name))
            assertTrue(draw(copies = floatArrayOf(-1f, 0f, 128f, 0f, 1f, 0f)))
            assertTrue(Core.moveStroke(floatArrayOf(36f, 30f, 1f, 41f, 29f, 1f, 47f, 28f, 1f), 3))
            assertTrue(Core.endStroke())
            val pixels = IntArray(128 * 64)
            assertTrue(Core.readLayer(0, pixels))
            for (half in 0..1) assertTrue(pixels.indices.any { it % 128 / 64 == half && pixels[it] != 0 }, name)
            assertTrue(Core.setLayerAlphaLocked(0, true))
            assertFalse(draw(erase = true))
            assertTrue(Core.setLayerLocked(0, true))
            assertFalse(draw())
        }
    }

    @Test
    fun alphaLockAndInvalidSamplesDoNotExpandThePaintedArea() {
        if (!Core.hasKritaBrushes()) return
        val original = IntArray(128 * 64)
        original[32 * 128 + 30] = 0x80700011.toInt()
        assertTrue(Core.replaceDocument(128, 64, listOf(LayerInfo(1, "Ink", true, 255)), arrayOf(original), 0))
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        assertTrue(draw())
        assertFalse(Core.moveStroke(floatArrayOf(12f, 12f, 1f, Float.NaN, 19f, 1f), 2))
        assertTrue(Core.endStroke())
        val result = IntArray(original.size)
        assertTrue(Core.readLayer(0, result))
        assertFalse(result.contentEquals(original))
        assertTrue(result.indices.all { (result[it] ushr 24) == (original[it] ushr 24) })
        assertNotNull(Core.loadKritaPreset("Eraser_circle.kpp"))
        val locked = Core.info()
        assertFalse(draw())
        assertEquals(locked, Core.info())
        assertTrue(Core.setLayerAlphaLocked(0, false))
        assertTrue(draw())
        assertTrue(Core.endStroke())
        assertTrue(Core.readLayer(0, result))
        assertEquals(0, result[32 * 128 + 30] ushr 24)
    }
}
