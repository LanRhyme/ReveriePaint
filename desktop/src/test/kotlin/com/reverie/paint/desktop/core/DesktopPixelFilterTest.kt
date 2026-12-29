// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction.*
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D
import kotlin.test.*

class DesktopPixelFilterTest {
    private val ink = LayerInfo(1, "Ink", true, 255)

    @AfterTest
    fun close() = Core.closeDocument()

    private fun pixels(index: Int = 0, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }

    private fun frame() = Core.info().let { doc ->
        ByteArray(doc.width * doc.height * 4).also { assertTrue(Core.renderFrame(it)) }
    }

    @Test
    fun fullWidthCanvasFilterAndLayerPreviewsMatchCommitAndCompareWithoutChangingHistory() {
        val w = 1024
        val h = 2
        val source = IntArray(w * h) { 0xff000000.toInt() or (it * 0x017a) }
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(source), 0))
        val original = frame()
        val invert = Invert.encode()
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, h, 0, invert))
        assertContentEquals(original, Core.renderPixelFilterPreview(w, h, 0, invert, original = true))
        assertFalse(original.contentEquals(preview))
        assertTrue(Core.applyPixelFilter(0, invert))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())

        assertTrue(Core.editNode(0, AddAdjustment, Desaturate.encode(), "Filter"))
        val before = Core.info()
        val committed = frame()
        assertFalse(original.contentEquals(committed))
        fun layer(width: Int, height: Int, compare: Boolean = false) =
            Core.renderAdjustmentPreview(width, height, 1, SetAdjustment.code, invert, compare)
        assertNull(layer(w + 1, 1))
        assertNull(layer(1, w + 1))
        assertContentEquals(preview, layer(w, h))
        assertContentEquals(original, layer(w, h, compare = true))
        assertContentEquals(committed, frame())
        assertEquals(before, Core.info())
        assertTrue(Core.editNode(1, SetAdjustment, invert))
        assertContentEquals(preview, frame())
    }

    @Test
    fun adjustmentTilesKeepThinLinesMaskedEdgesAndFullResolutionBlurWithoutChangingHistory() {
        val w = 2048
        val h = 64
        val red = 0xffff0000.toInt()
        val original = IntArray(w * h) { if (it % w == 100 || it % w == 511) red else 0 }
        val mask = IntArray(w * h) { if (it % w == 511) 0xff808080.toInt() else -1 }
        assertTrue(Core.replaceDocument(
            w, h, listOf(ink.copy(node = LayerNode(maskEnabled = true))), arrayOf(original), 0, arrayOf(mask),
        ))
        assertTrue(Core.setSelection(0, 0, 12, 12))
        val baseline = frame()
        val before = Core.info()
        fun projection(value: Int, compare: Boolean = false): ByteArray {
            assertTrue(Core.previewAdjustmentTiles(0, AddAdjustment.code, value, compare))
            return ByteArray(w * h * 4).also { assertTrue(Core.renderTile(it, 0, 0, w, h)) }
        }
        val invert = Invert.encode()
        val preview = projection(invert)
        assertContentEquals(byteArrayOf(-1, -1, 0, -1), preview.copyOfRange(400, 404))
        assertEquals(128, preview[511 * 4 + 3].toInt() and 255)
        assertContentEquals(baseline, projection(invert, compare = true))
        assertContentEquals(preview, projection(invert))
        assertEquals(red, Core.pick(100, 0))
        assertContentEquals(baseline, frame())
        val blur = Gaussian.encode(listOf(3))
        val softened = projection(blur)
        assertTrue((softened[512 * 4 + 3].toInt() and 255) in 1..127)
        assertFalse(Core.previewAdjustmentTiles(0, SetAdjustment.code, blur, false))
        assertEquals(before, Core.info())
        assertContentEquals(mask, pixels(mask = true))
        assertContentEquals(original, pixels())
        assertTrue(Core.editNode(0, AddAdjustment, blur, "Blur"))
        assertContentEquals(softened, frame())
        assertTrue(Core.undo())
        assertContentEquals(baseline, frame())
        assertTrue(Core.beginStroke(1.5f, .5f, 1f, red, 2f, Core.ROUND))
        assertFalse(Core.previewAdjustmentTiles(0, AddAdjustment.code, invert, false))
        Core.cancelStroke()
        assertContentEquals(baseline, frame())
    }

    @Test
    fun pixelTilesUseTheActualBlurRadiusBeforeTheUpperEffectAndLeaveNoProjectionBehind() {
        val w = 2048
        val h = 32
        val original = IntArray(w * h) { if (it % w == 511) 0xffff0000.toInt() else 0 }
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(original), 0))
        assertTrue(Core.editNode(0, AddAdjustment, Invert.encode(), "Film"))
        assertTrue(Core.selectLayer(0))
        val targets = intArrayOf(0)
        val blur = Gaussian.encode(listOf(3))
        val baseline = frame()
        val info = Core.info()
        fun read(compare: Boolean): ByteArray {
            assertTrue(Core.previewPixelFilterTiles(targets, blur, compare))
            return ByteArray(w * h * 4).also { assertTrue(Core.renderTile(it, 0, 0, w, h)) }
        }
        val preview = read(false)
        assertTrue((preview[512 * 4 + 3].toInt() and 255) in 1..127)
        assertContentEquals(baseline, read(true))
        assertContentEquals(preview, read(false))
        assertEquals(info, Core.info())
        assertContentEquals(original, pixels())
        assertContentEquals(baseline, frame())
        assertTrue(Core.applyPixelFilter(targets, blur))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertContentEquals(baseline, frame())
    }

    @Test
    fun hudEndpointsKeepTheirCodesAndMatchAndroidKernelLimitsAtEveryPreviewScale() {
        val w = 101
        val h = 23
        // Keep neighbouring colors inside the surface blur threshold, with visible channel differences.
        val source = IntArray(w * h) { ((it * 1103515245) and 0x1f1f1f) or 0xff4080c0.toInt() }
        val limits = listOf(
            Triple(Mosaic, 80, 64), Triple(Glitch, 50, 40), Triple(OilPaint, 8, 5),
            Triple(Defocus, 50, 30), Triple(SurfaceBlur, 15, 6),
            Triple(Invert, 0, 100), Triple(Desaturate, 0, 100),
        )
        for ((filter, requested, effective) in limits) {
            fun code(value: Int) = filter.encode(listOf(value) + filter.defaults.drop(1))
            val input = code(requested)
            val reference = code(effective)
            assertEquals(filter, LayerAdjustment.decode(input))
            assertEquals(requested, filter.values(input).first())
            assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(source), 0))
            for ((width, height) in listOf(w to h, 40 to 9)) {
                fun layer(arg: Int) = assertNotNull(
                    Core.renderAdjustmentPreview(width, height, 0, AddAdjustment.code, arg, false),
                )
                fun paint(arg: Int) = assertNotNull(Core.renderPixelFilterPreview(width, height, 0, arg))
                assertContentEquals(layer(reference), layer(input), filter.name)
                assertContentEquals(paint(reference), paint(input), filter.name)
            }
            val before = frame()
            assertTrue(Core.editNode(0, AddAdjustment, input, filter.name))
            assertEquals(input, Core.info().layers.last().node.argument)
            val expected = frame()
            assertFalse(before.contentEquals(expected), filter.name)
            assertTrue(Core.undo())
            assertTrue(Core.applyPixelFilter(0, input))
            assertContentEquals(expected, frame(), filter.name)
            assertTrue(Core.undo())
            assertContentEquals(before, frame())

            val invalid = code(filter.ranges[0].last) + (1 shl 16)
            assertNull(LayerAdjustment.decode(invalid))
            assertFalse(Core.editNode(0, AddAdjustment, invalid))
            assertFalse(Core.applyPixelFilter(0, invalid))
            assertContentEquals(before, frame())
        }
    }

    @Test
    fun allAvailablePresetsPreviewTheCommittedProjectionAndOnlyEditSelectedPaint() {
        val w = 71
        val h = 19
        val background = IntArray(w * h) { 0x80664422.toInt() }
        val source = IntArray(w * h) { i -> if (i % 7 == 0) 0x0000abcd else i * 1103515245 }
        val mask = IntArray(w * h) { if (it % 5 == 0) 0xff808080.toInt() else -1 }
        val layers = listOf(
            ink.copy(name = "Paper"),
            ink.copy(id = 2, opacity = 203, node = LayerNode(maskEnabled = true)),
        )
        for (filter in LayerAdjustment.entries) {
            assertTrue(Core.replaceDocument(w, h, layers, arrayOf(background, source), 1, arrayOf(null, mask)))
            assertTrue(Core.setSelection(58, 1, 9, 15))
            val before = Core.info()
            val value = filter.encode()
            val mapping = LayerMapping.defaultFor(filter)
            val projected = Core.renderPixelFilterPreview(w, h, 1, value, mapping = mapping)
            assertEquals(before, Core.info())
            assertNotNull(projected, filter.name)
            assertEquals(1, Core.beginRenderTiles(IntArray(32)))
            assertNotNull(Core.renderPixelFilterPreview(17, 5, 1, value, mapping = mapping))
            val original = Core.renderPixelFilterPreview(w, h, 1, value, true, mapping)
            assertEquals(0, Core.beginRenderTiles(IntArray(32)))
            assertContentEquals(frame(), original)
            assertContentEquals(source, pixels(1))
            assertEquals(before, Core.info())
            assertTrue(Core.applyPixelFilter(1, value, mapping), filter.name)
            val committed = Core.info()
            assertEquals(before.layers, committed.layers)
            assertEquals(before.selection, committed.selection)
            assertContentEquals(projected, frame(), filter.name)
            assertContentEquals(mask, pixels(1, mask = true))
            assertContentEquals(background, pixels())
            val changed = pixels(1)
            assertTrue(changed.indices.all { i ->
                (i % w in 58..66 && i / w in 1..15) || changed[i] == source[i]
            })
            if (changed.contentEquals(source)) {
                assertEquals(before, committed)
            } else {
                assertEquals(before.undoCount + 1, committed.undoCount)
                assertTrue(Core.undo())
                assertEquals(before.selection, Core.info().selection)
                assertContentEquals(source, pixels(1))
                assertTrue(Core.redo())
                assertEquals(committed.selection, Core.info().selection)
                assertContentEquals(changed, pixels(1))
            }
        }
    }

    @Test
    fun blurReadsOutsideSelectionAndWritesAcrossEmptyTileBoundariesUnderAnotherSpatialFilter() {
        val w = 129
        val h = 21
        val source = IntArray(w * h) { if (it % w < 64) -1 else 0 }
        assertTrue(Core.replaceDocument(w, h, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.editNode(0, AddAdjustment, Gaussian.encode(listOf(3)), "Halo"))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setSelection(64, 10, 1, 1))
        val value = Gaussian.encode(listOf(5))
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, h, 0, value))
        assertTrue(Core.applyPixelFilter(0, value))
        val output = pixels()
        val selected = w * 10 + 64
        assertTrue(output[selected] ushr 24 in 1..254)
        assertTrue(output.indices.all { it == selected || output[it] == source[it] })
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.setLayerAlphaLocked(0, true))
        val before = Core.info()
        assertTrue(Core.applyPixelFilter(0, value))
        assertContentEquals(source, pixels())
        assertEquals(before, Core.info())
    }

    @Test
    fun curveMappingAndAlphaLockPreserveHiddenColorsAndNoOpKeepsRedo() {
        val source = intArrayOf(0xff123456.toInt(), 0x40abcdef, 0x00123456)
        val locked = ink.copy(alphaLocked = true)
        assertTrue(Core.replaceDocument(3, 1, listOf(locked), arrayOf(source), 0))
        val mapping = LayerMapping.Curves().let { defaults ->
            val inverted = listOf(Point2D(0f, 255f), Point2D(255f, 0f))
            defaults.copy(channels = listOf(inverted) + defaults.channels.drop(1))
        }
        assertTrue(Core.applyPixelFilter(0, Curves.encode(), mapping))
        assertContentEquals(intArrayOf(0xffedcba9.toInt(), 0x40543210, 0x00123456), pixels())
        assertTrue(Core.undo())
        val before = Core.info()
        assertTrue(Core.applyPixelFilter(0, Curves.encode(), LayerMapping.Curves()))
        assertEquals(before, Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.applyPixelFilter(0, Lineart.encode()))
        assertEquals(0x40, pixels()[1] ushr 24)
        assertEquals(source.last(), pixels().last())
    }

    @Test
    fun rejectsInvalidMappingsStaleTargetsAndMasksWithoutChangingHistory() {
        val code = Invert.encode()
        fun reject(index: Int = 0, value: Int = code, mapping: LayerMapping? = null) {
            val before = Core.info()
            assertNull(Core.renderPixelFilterPreview(2, 1, index, value, mapping = mapping))
            assertFalse(Core.applyPixelFilter(index, value, mapping))
            assertEquals(before, Core.info())
        }
        assertTrue(Core.newDocument(2, 1, 0))
        assertTrue(Core.fill(0, 0, -1))
        reject(-1)
        reject(value = -1)
        reject(value = Curves.encode())
        reject(value = GradientMap.encode(), mapping = LayerMapping.Curves())
        assertNull(Core.renderPixelFilterPreview(0, 1, 0, code))
        assertNull(Core.renderPixelFilterPreview(1025, 1, 0, code))
        assertTrue(Core.setLayerLocked(0, true))
        reject()
        assertTrue(Core.setLayerLocked(0, false))
        assertTrue(Core.setLayerVisible(0, false))
        reject()
        assertTrue(Core.setLayerVisible(0, true))
        assertTrue(Core.editNode(0, AddMask))
        reject()
        assertContentEquals(intArrayOf(-1, -1), pixels(mask = true))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.editNode(0, AddAdjustment, code, "Invert"))
        reject()
        reject(1)
        assertContentEquals(intArrayOf(-1, -1), pixels())
    }

    @Test
    fun gradientAndTonePreviewsMixEachStraightChannelOnceAcrossAllSelectionWeights() {
        val source = IntArray(256) { 0xc0ff0000.toInt() }
        val color = 0x550000ff
        val ramp = LayerMapping.Gradient(listOf(GradientColorStop(0f, color), GradientColorStop(1f, color)))
        val value = GradientMap.encode()
        // Android blendWithSelectionMask blends the gradient result (alpha 192 * 85 / 255) byte by byte.
        val expected = IntArray(256) { m ->
            val alpha = (192 * (255 - m) + 64 * m + 127) / 255
            (alpha shl 24) or ((255 - m) shl 16) or m
        }
        assertTrue(Core.replaceDocument(
            256, 1, listOf(ink), arrayOf(source), 0,
            selections = listOf(StoredSelectionInfo("ramp", "Ramp")),
            selectionMasks = arrayOf(ByteArray(256) { it.toByte() }),
        ))
        assertTrue(Core.loadSelection("ramp", 0))
        val before = Core.info()
        val original = frame()
        val preview = assertNotNull(Core.renderPixelFilterPreview(256, 1, 0, value, mapping = ramp))
        assertContentEquals(original, Core.renderPixelFilterPreview(256, 1, 0, value, true, ramp))
        assertContentEquals(preview, Core.renderTonePreview(256, 1, ramp.table(), true, 255))
        assertEquals(before, Core.info())
        assertTrue(Core.applyPixelFilter(0, value, ramp))
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, frame())
        assertEquals(before.selection, Core.info().selection)
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertTrue(Core.applyTone(ramp.table(), true, 255))
        assertContentEquals(expected, pixels())
        assertContentEquals(preview, frame())
    }

    @Test
    fun featheredBlurUnderAnAdjustmentBlendsNewCoverageBeforeLayerProjection() {
        val w = 129
        val source = IntArray(w) { if (it < 64) -1 else 0 }
        val value = Gaussian.encode(listOf(5))
        assertTrue(Core.replaceDocument(w, 1, listOf(ink), arrayOf(source), 0))
        assertTrue(Core.applyPixelFilter(0, value))
        val blurred = pixels()
        assertTrue(blurred[64] ushr 24 in 2..254)
        val mask = ByteArray(w).apply { this[64] = 128.toByte() }
        assertTrue(Core.replaceDocument(
            w, 1, listOf(ink, ink.copy(id = 2)), arrayOf(source, source), 1,
            selections = listOf(StoredSelectionInfo("soft", "Soft")), selectionMasks = arrayOf(mask),
        ))
        assertTrue(Core.editNode(1, AddAdjustment, Invert.encode(), "Invert"))
        assertTrue(Core.loadSelection("soft", 0))
        val targets = intArrayOf(0, 1)
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, 1, targets, value))
        val expected = source.copyOf()
        expected[64] = ((((blurred[64] ushr 24) * 128 + 127) / 255) shl 24) or 0x808080
        assertTrue(Core.applyPixelFilter(targets, value))
        for (index in targets) assertContentEquals(expected, pixels(index))
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        for (index in targets) assertContentEquals(source, pixels(index))
        assertTrue(Core.redo())
        assertContentEquals(preview, frame())
    }

    @Test
    fun batchCurvesRespectSoftSelectionAndMaskWhileClonesFollowTheSourceAcrossOneUndo() {
        val w = 256
        val black = 0xff000000.toInt()
        val white = -1
        val mask = IntArray(w) { if (it < 128) black else white }
        val bottom = IntArray(w) { black }
        val upper = IntArray(w) { white }
        val untouched = IntArray(w) { 0x40887766 }
        val layers = listOf(
            ink.copy(node = LayerNode(depth = 1)),
            ink.copy(node = LayerNode(depth = 1, maskEnabled = true)),
            ink.copy(node = LayerNode(LayerKind.Group)),
            ink.copy(opacity = 118),
            ink.copy(opacity = 99, node = LayerNode(LayerKind.Clone, argument = 0)),
        )
        assertTrue(Core.replaceDocument(
            w, 1, layers, arrayOf(bottom, upper, intArrayOf(), untouched, intArrayOf()), 2,
            arrayOf(null, mask, null, null, null),
            selections = listOf(StoredSelectionInfo("ramp", "Ramp")),
            selectionMasks = arrayOf(ByteArray(w) { it.toByte() }),
        ))
        assertTrue(Core.loadSelection("ramp", 0))
        val mapping = LayerMapping.Curves().let { identity ->
            val curve = listOf(Point2D(0f, 255f), Point2D(255f, 0f))
            identity.copy(channels = listOf(curve) + identity.channels.drop(1))
        }
        val code = Curves.encode()
        val targets = intArrayOf(1, 0)
        val before = Core.info()
        val original = frame()
        fun tiles(compare: Boolean): ByteArray {
            assertTrue(Core.previewPixelFilterTiles(targets, code, compare, mapping))
            return ByteArray(w * 4).also { assertTrue(Core.renderTile(it, 0, 0, w, 1)) }
        }
        assertFalse(Core.previewPixelFilterTiles(intArrayOf(1, 1), code, false, mapping))
        assertFalse(Core.previewPixelFilterTiles(targets, Invert.encode(), false, mapping))
        assertFalse(Core.previewPixelFilterTiles(targets, code, false, mapping, intArrayOf(-1)))
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, 1, targets, code, false, mapping))
        assertContentEquals(preview, tiles(false))
        assertContentEquals(original, tiles(true))
        assertContentEquals(preview, tiles(false))
        assertContentEquals(original, frame())
        assertFalse(original.contentEquals(preview))
        assertContentEquals(original, Core.renderPixelFilterPreview(w, 1, targets, code, true, mapping))
        assertContentEquals(original, frame())
        assertContentEquals(bottom, pixels(0))
        assertContentEquals(upper, pixels(1))
        assertEquals(before, Core.info())
        assertTrue(Core.applyPixelFilter(targets, code, mapping))
        val committed = Core.info()
        assertEquals(before.undoCount + 1, committed.undoCount)
        assertEquals(before.active, committed.active)
        assertEquals(before.layers, committed.layers)
        assertEquals(before.selection, committed.selection)
        fun checkResult() {
            assertContentEquals(IntArray(w) { black or (it * 0x010101) }, pixels(0))
            assertContentEquals(IntArray(w) { white - it * 0x010101 }, pixels(1))
            assertContentEquals(mask, pixels(1, mask = true))
            assertContentEquals(untouched, pixels(3))
            assertContentEquals(pixels(0), pixels(4))
            assertContentEquals(preview, frame())
        }
        checkResult()
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertContentEquals(bottom, pixels(0))
        assertContentEquals(upper, pixels(1))
        assertContentEquals(original, frame())
        // A batch that changes no pixels must not discard the previous edit's redo entry.
        assertTrue(Core.applyPixelFilter(targets, code, LayerMapping.Curves()))
        assertEquals(before.copy(redoCount = 1), Core.info())
        assertTrue(Core.redo())
        assertEquals(committed, Core.info())
        checkResult()
    }

    @Test
    fun batchBlurSamplesEachPlaneIndependentlyAndHonorsItsAlphaLockUnderASpatialAdjustment() {
        val w = 129
        val h = 1024
        val bottom = IntArray(w * h) { if (it % w < 64) -1 else 0 }
        val top = IntArray(w * h) { if (it % w < 64) 0xff0000ff.toInt() else 0x40ff0000 }
        val blur = Gaussian.encode(listOf(5))
        val layers = listOf(
            ink, ink.copy(alphaLocked = true),
            ink.copy(node = LayerNode(LayerKind.Adjustment, argument = Gaussian.encode(listOf(3)))),
        )
        assertTrue(Core.replaceDocument(w, h, layers, arrayOf(bottom, top, intArrayOf()), 2))
        assertTrue(Core.setSelection(64, 10, 1, 1))
        val targets = intArrayOf(0, 1)
        val original = frame()
        val preview = assertNotNull(Core.renderPixelFilterPreview(w, h, targets, blur, false))
        assertNotNull(Core.renderPixelFilterPreview(33, 7, targets, blur, false))
        assertContentEquals(original, Core.renderPixelFilterPreview(w, h, targets, blur, true))
        assertTrue(Core.applyPixelFilter(targets, blur))
        val selected = 10 * w + 64
        val lower = pixels(0)
        val upper = pixels(1)
        assertTrue(lower[selected] ushr 24 in 1..254)
        assertEquals(0x40, upper[selected] ushr 24)
        assertNotEquals(top[selected], upper[selected])
        assertTrue(lower.indices.all { it == selected || (lower[it] == bottom[it] && upper[it] == top[it]) })
        assertContentEquals(preview, frame())
        assertTrue(Core.undo())
        assertContentEquals(original, frame())
        assertContentEquals(bottom, pixels(0))
        assertContentEquals(top, pixels(1))
    }

    @Test
    fun batchRejectsAnyInvalidOrProtectedTargetWithoutPartiallyEditingTheFirstLayer() {
        val child = ink.copy(node = LayerNode(depth = 1))
        val group = ink.copy(node = LayerNode(LayerKind.Group))
        val code = Invert.encode()
        val layers = listOf(
            ink.copy(isBackground = true), ink, ink.copy(locked = true), ink.copy(visible = false),
            child, group.copy(locked = true), child, group.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, argument = 1)),
            ink.copy(node = LayerNode(LayerKind.Adjustment, argument = code)),
            ink.copy(node = LayerNode(LayerKind.Pattern, argument = (1 shl 16) or 1)), ink,
        )
        val data = Array(layers.size) {
            when (layers[it].node.kind) {
                LayerKind.Pattern, LayerKind.Paint -> intArrayOf(-1)
                else -> intArrayOf()
            }
        }
        assertTrue(Core.replaceDocument(1, 1, layers, data, 11))
        fun reject(targets: IntArray, value: Int = code, mapping: LayerMapping? = null) {
            val before = Core.info()
            assertNull(Core.renderPixelFilterPreview(1, 1, targets, value, false, mapping))
            assertFalse(Core.applyPixelFilter(targets, value, mapping))
            assertEquals(before, Core.info())
            assertContentEquals(data[1], pixels(1))
            assertContentEquals(data[11], pixels(11))
        }
        assertNull(Core.renderPixelFilterPreview(0, 1, intArrayOf(1, 11), code))
        assertNull(Core.renderPixelFilterPreview(1, 1025, intArrayOf(1, 11), code))
        reject(intArrayOf())
        reject(IntArray(Core.MAX_LAYERS + 1) { it })
        for (bad in listOf(-1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, layers.size)) reject(intArrayOf(1, bad))
        reject(intArrayOf(1, 11), -1)
        reject(intArrayOf(1, 11), Curves.encode())
        reject(intArrayOf(1, 11), GradientMap.encode(), LayerMapping.Curves())
        assertTrue(Core.editNode(11, AddMask))
        reject(intArrayOf(1, 11))
        assertTrue(Core.selectLayer(11))
        // A reduced target set may contain a single non-active paint layer.
        val targets = intArrayOf(1)
        assertNotNull(Core.renderPixelFilterPreview(1, 1, targets, code, false))
        assertTrue(Core.applyPixelFilter(targets, code))
        assertEquals(11, Core.info().active)
        assertEquals(0xff000000.toInt(), pixels(1).single())
        assertEquals(-1, pixels(11).single())
    }
}
