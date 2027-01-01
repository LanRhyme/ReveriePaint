// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.DefaultStampInput
import com.reverie.paint.studio.RasterBrushSettings
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopStampPreviewTest {
    private val root = createTempDirectory("preview-brushes-").toFile()
    private val surfaces = DesktopRasterSurface(DesktopBrushAssets(root))
    private val config = floatArrayOf(20f, 1f, .85f, 0f, .15f)

    @AfterTest fun cleanup() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun solid(
        values: FloatArray = config, shape: ByteArray = byteArrayOf(-1),
        surface: Long = 0, scatter: Float = 0f, packet: FloatArray? = null,
    ) = Core.renderStampPreview(values, 1, 1, shape, surface, scatter, false, .3f, .1f, 1f, packet)

    @Test fun invalidInputsAndAnActiveDocumentStrokeRejectOnlyThePreview() {
        Core.closeDocument()
        assertNull(solid())
        assertTrue(Core.newDocument(40, 30, 0))
        assertNull(solid(FloatArray(4)))
        assertNull(solid(FloatArray(6)))
        assertNull(solid(config + FloatArray(256)))
        assertNull(solid(config + FloatArray(258)))
        for (invalid in listOf(Float.NaN, -1f, 1.01f, Float.POSITIVE_INFINITY)) {
            assertNull(solid(config + FloatArray(257).also { it[256] = invalid }))
        }
        for (index in config.indices) assertNull(solid(config.copyOf().also { it[index] = Float.NaN }))
        assertNull(solid(shape = ByteArray(0)))
        assertNull(solid(shape = ByteArray(2)))
        assertNull(solid(surface = -1))
        assertNull(solid(scatter = -1f))
        assertNull(solid(packet = FloatArray(7)))
        assertTrue(Core.beginStroke(12f, 8f, 1f, -1, 4f, Core.ROUND))
        assertNull(solid())
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertNotNull(solid())
        assertTrue(Core.redo())
    }

    @Test fun thePressureSwitchAndCurveChangeThePreviewLikeTheyChangeAnActualStroke() {
        if (bundledKrita) return
        assertTrue(Core.newDocument(40, 30, 0))
        val base = assertNotNull(DesktopBundledStamps.initial)
        fun strip(curve: Int, enabled: Boolean = true): ByteArray {
            val input = DefaultStampInput.copy(pressureEnabled = enabled, pressureCurve = curve)
            val preset = StampPreset(30f, 1f, 1f, .15f, 0f, 1f, input = input)
            val settings = RasterBrushSettings(.15f, 0f, 0f, true, preset)
            return assertNotNull(surfaces.renderStampPreview(base, settings))
        }
        fun coverage(bytes: ByteArray) = (3 until bytes.size step 4).sumOf { bytes[it].toInt() and 255 }
        val normal = strip(0)
        val full = strip(0, false)
        assertTrue(coverage(full) > coverage(strip(1)))
        assertTrue(coverage(strip(1)) > coverage(normal))
        assertTrue(coverage(normal) > coverage(strip(2)))
        assertFalse(normal.contentEquals(strip(3)))
        for (curve in 1..3) assertContentEquals(full, strip(curve, false))
        assertFalse(Core.info().canUndo)
    }

    @Test fun aWetStripShowsTheActualDraggedPixelsInAdditionToTheTestStripes() {
        assertTrue(Core.newDocument(48, 48, 0))
        val base = StampPreset(20f, 1f, 1f, .3f, .1f, 1f)
        fun sample(wet: StampSmudge) = assertNotNull(solid(packet = base.copy(smudge = wet).stampPacket()))
        val unchanged = sample(StampSmudge(length = 0f))
        val moved = sample(StampSmudge())
        assertFalse(unchanged.contentEquals(moved))
        assertContentEquals(moved, sample(StampSmudge(overlayMode = true)))
        assertFalse(Core.info().canUndo)
    }

    @Test fun everyLibraryStripRendersWithoutMutatingTheScratchpadSelectionPixelsOrRedo() {
        if (bundledKrita) return
        assertTrue(Core.newDocument(64, 32, 0))
        assertTrue(Core.fill(0, 0, 0xffaa22bb.toInt()))
        assertTrue(Core.setSelection(6, 5, 15, 19))
        assertTrue(Core.addLayer("Temporary"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(before.canRedo)
        val original = IntArray(64 * 32).also { assertTrue(Core.render(it)) }
        val scratch = ByteArray(40 * 30 * 4)
        val line = floatArrayOf(10f, 9f, .7f, 22f, 15f, 1f)
        fun draw(op: Int, count: Int = 0) = Core.processScratchpad(
            op, 40, 30, line, count, Core.ROUND, -1, 6f, 1f, 0f, .1f, 0, 1f, .7f, scratch,
        )
        assertEquals(2, draw(Core.SCRATCH_BEGIN, 2))
        val initial = scratch.copyOf()
        val names = DesktopBundledStamps.names
        assertTrue(names.isNotEmpty())
        val blank = names.filter { name ->
            val strip = assertNotNull(surfaces.renderStampPreview(name, null), name)
            assertEquals(360 * 56 * 4, strip.size, name)
            (3 until strip.size step 4).none { strip[it] != 0.toByte() }
        }
        assertTrue(blank.isEmpty(), blank.toString())
        assertEquals(1, draw(Core.SCRATCH_END))
        assertContentEquals(initial, scratch)
        assertEquals(0, draw(Core.SCRATCH_UNDO))
        assertTrue(scratch.all { it == 0.toByte() })
        assertEquals(before, Core.info())
        assertContentEquals(original, IntArray(original.size).also { assertTrue(Core.render(it)) })
        assertTrue(Core.redo())
    }

    @Test fun aCopyCanEditItsShapeWithoutReplacingTheCachedFactoryPreview() {
        if (bundledKrita) return
        assertTrue(Core.newDocument(40, 30, 0))
        val base = assertNotNull(DesktopBundledStamps.initial)
        val preset = StampPreset(9f, .4f, .7f, .4f, .2f, .1f)
        val settings = RasterBrushSettings(1.1f, 14f, .65f, false, preset)
        val default = assertNotNull(surfaces.renderStampPreview(base, null))
        val edited = assertNotNull(surfaces.renderStampPreview(base, settings))
        assertFalse(default.contentEquals(edited))
        assertNull(surfaces.renderStampPreview(base, settings.copy(angle = 181f)))
        val engine = Executors.newSingleThreadScheduledExecutor()
        try {
            val previews = DesktopBrushPreviews(engine) { false }
            runBlocking {
                val image = assertNotNull(previews.renderRaster(base, null, surfaces))
                assertNotSame(image, assertNotNull(previews.renderRaster(base, settings, surfaces)))
                assertSame(image, previews.renderRaster(base, null, surfaces))
            }
        } finally {
            engine.shutdown()
        }
        assertFalse(Core.info().canUndo)
    }
}
