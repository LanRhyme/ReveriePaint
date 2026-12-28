// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry as Geometry
import kotlin.test.*

class DesktopClipboardTransformTest {
    private val width = 128
    private val height = 80
    private val size = width * height
    private val base = IntArray(size).also { it[1] = 0xff123456.toInt() }
    private val targets = intArrayOf(1)
    private val bounds = intArrayOf(8, 8, 48, 48)
    private val source = IntArray(48 * 48) { 0x80ff0080.toInt() }
    private val mode = 3

    @AfterTest fun close() = Core.closeDocument()

    private fun open() {
        val layer = LayerInfo(1, "Ink", true, 255)
        assertTrue(Core.replaceDocument(
            width, height, listOf(layer, layer.copy(id = 2)), arrayOf(IntArray(size), base), 1,
            selections = listOf(StoredSelectionInfo("soft", "Soft")),
            selectionMasks = arrayOf(ByteArray(size) { 64 }),
        ))
        assertTrue(Core.loadSelection("soft", 0))
    }

    private fun pixels() = IntArray(size).also { assertTrue(Core.readLayer(1, it)) }
    private fun frame() = ByteArray(size * 4).also { assertTrue(Core.renderFrame(it)) }
    private fun stage(info: DocumentInfo = Core.info(), argb: IntArray = source) =
        Core.beginClipboardTransform(info.revision, info.layers[1].id, argb, 48, 48, 8, 8)

    @Test fun cancelledPreviewCannotBeAppliedOrReplaceTheNextPaste() {
        open()
        val info = Core.info()
        assertFalse(stage(info.copy(revision = info.revision + 1)))
        assertFalse(stage(argb = source.copyOf(100)))
        assertFalse(stage(argb = IntArray(source.size)))
        assertTrue(stage())
        assertFalse(stage())
        assertNull(Core.transformBounds(intArrayOf(0), mode))
        assertNull(Core.transformBounds(intArrayOf(0, 1), mode))
        assertContentEquals(bounds, Core.transformBounds(targets, mode))
        Core.cancelClipboardTransform()
        Core.cancelClipboardTransform()
        assertNull(Core.transformBounds(targets, mode))
        assertFalse(Core.applyLayersTransform(targets, bounds, 0f, 0f, 1f, 1f, 0f, true, mode))
        assertEquals(info, Core.info())
        assertContentEquals(base, pixels())
        assertTrue(stage())
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.selectLayer(1))
        assertNull(Core.transformBounds(targets, mode))
    }

    @Test fun previewAndOneStepCommitUseOnlyTheClipboardCoverageInAllTransformModes() {
        val perspective = floatArrayOf(66f, 9f, 116f, 10f, 118f, 63f, 64f, 61f)
        val mesh = FloatArray(32) { k ->
            val i = k / 2
            if (k % 2 == 0) 64f + (i % 4) * 16f else 8f + (i / 4) * 16f
        }.also { it[10] += 3f }
        val puppet = floatArrayOf(Geometry.DENSITY_NORMAL.toFloat()) +
            Geometry.packPins(listOf(PuppetPin(32f, 32f, 88f, 32f)))
        for (case in 0..4) {
            open()
            val original = Core.info()
            assertTrue(stage())
            val quad = perspective.takeIf { case == 2 }
            val grid = mesh.takeIf { case == 3 }
            val pins = puppet.takeIf { case == 4 }
            val result = if (pins != null) arrayOfNulls<FloatArray>(1) else null
            val dx = if (case == 1) 56f else 0f
            val image = assertNotNull(Core.renderLayersTransform(
                width, height, targets, bounds, dx, 0f, 1f, 1f, 0f, true, mode, quad, grid, pins, result,
            ))
            if (result != null) assertNotNull(Geometry.unpackMesh(assertNotNull(result[0])))
            assertEquals(original, Core.info())
            assertContentEquals(base, pixels())
            assertTrue(Core.applyLayersTransform(targets, bounds, dx, 0f, 1f, 1f, 0f, true, mode, quad, grid, pins))
            val saved = pixels()
            assertEquals(base[1], saved[1])
            val x = if (case == 0) 32 else 88
            assertEquals(source.first(), saved[width * 32 + x], "mode $case")
            assertContentEquals(image, frame())
            assertNull(Core.info().selection)
            assertNull(Core.transformBounds(targets, mode))
            assertTrue(Core.undo())
            assertContentEquals(base, pixels())
            assertEquals(original.selection, Core.info().selection)
            assertTrue(Core.redo())
            assertContentEquals(saved, pixels())
        }
    }
}
