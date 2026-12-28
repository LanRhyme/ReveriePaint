// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.PuppetMeshData
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.PuppetWarpGeometry as Geometry
import kotlin.math.PI
import kotlin.test.*

class DesktopPuppetTransformTest {
    private val width = 192
    private val height = 112
    private val size = width * height
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val single = intArrayOf(0)
    private val box = intArrayOf(16, 24, 160, 32)
    private val left = intArrayOf(16, 24, 48, 32)
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val source = IntArray(size) { i ->
        if (i / width !in 24..55) 0 else when (i % width) {
            in 16..63 -> red
            in 128..175 -> blue
            else -> 0
        }
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun open() {
        assertTrue(Core.replaceDocument(width, height, listOf(ink), arrayOf(source), 0))
        assertContentEquals(box, Core.transformBounds(single))
    }

    private fun index(x: Int, y: Int) = y * width + x
    private fun pixels() = IntArray(size).also { assertTrue(Core.readLayer(0, it)) }
    private fun frame() = ByteArray(size * 4).also { assertTrue(Core.renderFrame(it)) }
    private fun pose(vararg pins: PuppetPin, density: Int = Geometry.DENSITY_NORMAL) =
        floatArrayOf(density.toFloat()) + Geometry.packPins(pins.toList())

    private fun preview(
        puppet: FloatArray, result: Array<FloatArray?>? = null, bounds: IntArray = box, mode: Int = 0,
        quad: FloatArray? = null, mesh: FloatArray? = null,
    ) = Core.renderLayersTransform(
        width, height, single, bounds, 2f, 1f, .5f, 2f, 30f, false, mode, quad, mesh, puppet, result,
    )

    private fun commit(
        puppet: FloatArray, bounds: IntArray = box, mode: Int = 0, quad: FloatArray? = null, mesh: FloatArray? = null,
    ) = Core.applyLayersTransform(single, bounds, 2f, 1f, .5f, 2f, 30f, false, mode, quad, mesh, puppet)

    private class Projection(val image: ByteArray, val mesh: PuppetMeshData, val xy: FloatArray, val order: IntArray)

    private fun project(puppet: FloatArray, bounds: IntArray = box): Projection {
        val result = arrayOfNulls<FloatArray>(1)
        val image = assertNotNull(preview(puppet, result, bounds))
        val packed = assertNotNull(result[0])
        assertTrue(packed.all { it.isFinite() })
        val mesh = assertNotNull(Geometry.unpackMesh(packed))
        val vertices = mesh.numVerts
        val triangles = mesh.numTris
        assertEquals(2 + 4 * vertices + 4 * triangles, packed.size)
        assertEquals(vertices.toFloat(), packed[0])
        assertEquals(triangles.toFloat(), packed[1])
        val indices = 2 + 2 * vertices
        assertTrue(mesh.triIndices.indices.all { packed[indices + it] == mesh.triIndices[it].toFloat() })
        val start = indices + 3 * triangles
        val xy = packed.copyOfRange(start, start + 2 * vertices)
        val order = IntArray(triangles) { i -> packed[start + 2 * vertices + i].toInt() }
        assertTrue(order.indices.all { packed[start + 2 * vertices + it] == order[it].toFloat() })
        assertContentEquals(IntArray(triangles) { it }, order.sortedArray())
        return Projection(image, mesh, xy, order)
    }

    @Test fun densityRefinesBothSilhouettesWithoutBridgingTransparentSpace() {
        open()
        val original = frame()
        val before = Core.info()
        var previous = 0
        for (density in Geometry.DENSITY_SPARSE..Geometry.DENSITY_DENSE) {
            val projection = project(pose(density = density))
            val mesh = projection.mesh
            assertTrue(mesh.numTris > previous)
            previous = mesh.numTris
            assertTrue(Geometry.pointInAnyTriangle(mesh, 40f, 40f))
            assertTrue(Geometry.pointInAnyTriangle(mesh, 152f, 40f))
            assertFalse(Geometry.pointInAnyTriangle(mesh, 96f, 40f))
            val minX = (0 until mesh.numVerts).minOf { mesh.restVerts[2 * it] }
            assertEquals(16f - Geometry.DEFAULT_EXPANSION, minX, 1.5f)
            assertContentEquals(mesh.restVerts, projection.xy)
            assertContentEquals(IntArray(mesh.numTris) { it }, projection.order)
            assertContentEquals(original, projection.image)
        }
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
    }

    @Test fun twoPinsBendOneIslandAndLeaveTheUnpinnedIslandInPlace() {
        open()
        val pins = pose(PuppetPin(24f, 40f, 24f, 40f), PuppetPin(56f, 40f, 56f, 68f))
        val before = Core.info()
        val projected = project(pins)
        for (v in 0 until projected.mesh.numVerts) {
            val rest = projected.mesh.restVerts
            if (rest[2 * v] < 96f) continue
            assertEquals(rest[2 * v], projected.xy[2 * v])
            assertEquals(rest[2 * v + 1], projected.xy[2 * v + 1])
        }
        val hit = assertNotNull(Geometry.deformedToRestPoint(
            projected.mesh, projected.xy, projected.order, 56f, 68f,
        ))
        assertEquals(56f, hit.first, 4f)
        assertEquals(40f, hit.second, 4f)
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        // Android solves the preview for 6 iterations and the commit for 12. Check both at the constraints.
        for ((x, y) in listOf(24 to 40, 56 to 68, 152 to 40)) {
            val offset = index(x, y) * 4
            val pixel = if (x == 152) byteArrayOf(-1, 0, 0, -1) else byteArrayOf(0, 0, -1, -1)
            assertContentEquals(pixel, projected.image.copyOfRange(offset, offset + 4))
        }
        assertTrue(commit(pins))
        val after = Core.info()
        val bent = pixels()
        assertEquals(before.undoCount + 1, after.undoCount)
        assertEquals(red, bent[index(24, 40)])
        assertEquals(red, bent[index(56, 68)])
        assertEquals(blue, bent[index(152, 40)])
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(Core.redo())
        assertEquals(after, Core.info())
        assertContentEquals(bent, pixels())
    }

    @Test fun reversingDepthChangesTheTopIslandForBothPickingAndPainting() {
        for (depth in listOf(-2, 2)) {
            open()
            val pins = pose(
                PuppetPin(40f, 40f, 96f, 72f, depth = depth),
                PuppetPin(152f, 40f, 96f, 72f, depth = -depth),
            )
            val projected = project(pins)
            val hit = assertNotNull(Geometry.deformedToRestPoint(
                projected.mesh, projected.xy, projected.order, 96f, 72f,
            ))
            assertEquals(if (depth > 0) 40f else 152f, hit.first, .1f)
            assertEquals(40f, hit.second, .1f)
            assertTrue(commit(pins))
            assertContentEquals(projected.image, frame())
            val moved = pixels()
            assertEquals(if (depth > 0) red else blue, moved[index(96, 72)])
            assertEquals(0, moved[index(40, 40)])
            assertEquals(0, moved[index(152, 40)])
        }
    }

    @Test fun lockedQuarterTurnRotatesSelectedPixelsAndMaskWhileCutClearsTheMask() {
        val pins = pose(PuppetPin(40f, 40f, 80f, 74f, (PI / 2).toFloat(), rotationLocked = true))
        for (mode in listOf(0, 1)) {
            open()
            assertTrue(Core.setSelection(16, 24, 48, 32))
            assertContentEquals(left, Core.transformBounds(single, mode))
            val before = Core.info()
            val projected = assertNotNull(preview(pins, bounds = left, mode = mode))
            assertTrue(commit(pins, bounds = left, mode = mode))
            val after = Core.info()
            assertContentEquals(projected, frame())
            val moved = pixels()
            assertEquals(red, moved[index(80, 94)])
            assertEquals(0, moved[index(100, 74)])
            assertEquals(0, moved[index(40, 40)])
            assertEquals(blue, moved[index(152, 40)])
            assertTrue(Core.undo())
            assertEquals(before.copy(redoCount = 1), Core.info())
            assertContentEquals(source, pixels())
            assertTrue(Core.redo())
            assertEquals(after, Core.info())
            if (mode == 0) {
                assertTrue(Core.saveSelection("mapped", "Mapped"))
                val mask = assertNotNull(Core.storedSelectionMask("mapped"))
                assertEquals(255, mask[index(80, 94)].toInt() and 255)
                assertEquals(0, mask[index(100, 74)].toInt())
                assertEquals(0, mask[index(152, 40)].toInt())
            } else {
                assertNull(after.selection)
            }
        }
    }

    @Test fun noPinsAndStationaryPinsPreserveRedoAndAnEmptyLayerHasNoMesh() {
        open()
        val pin = PuppetPin(40f, 40f, 40f, 40f)
        assertTrue(commit(pose(pin.copy(curY = 80f))))
        assertTrue(Core.undo())
        val before = Core.info()
        for (pins in listOf(pose(), pose(pin), pose(pin.copy(rotationRad = 1f)))) {
            assertContentEquals(frame(), preview(pins))
            assertTrue(commit(pins))
            assertEquals(before, Core.info())
            assertContentEquals(source, pixels())
        }
        assertTrue(Core.redo())
        assertEquals(red, pixels()[index(40, 80)])
        assertTrue(Core.replaceDocument(width, height, listOf(ink), arrayOf(IntArray(size)), 0))
        val empty = Core.info()
        val result = arrayOfNulls<FloatArray>(1)
        val bounds = assertNotNull(Core.transformBounds(single))
        assertContentEquals(frame(), preview(pose(), result, bounds))
        assertContentEquals(floatArrayOf(0f, 0f), result[0])
        assertEquals(empty, Core.info())
    }

    @Test fun invalidPinsOptionsAndStaleBoundsNeverMutateTheDocument() {
        open()
        assertTrue(Core.setSelection(16, 24, 160, 32))
        val before = Core.info()
        val pin = PuppetPin(40f, 40f, 40f, 80f)
        val valid = pose(pin)
        val limit = floatArrayOf(1f) + Geometry.packPins(List(256) { pin.copy(curY = 40f) })
        assertNotNull(preview(limit))
        for (bad in listOf(
            floatArrayOf(), floatArrayOf(-1f), floatArrayOf(.5f), floatArrayOf(3f),
            valid.copyOf(7), valid.copyOf(9), limit.copyOf(limit.size + Geometry.PIN_STRIDE),
            pose(pin.copy(restX = Float.NaN)), pose(pin.copy(curY = Float.POSITIVE_INFINITY)),
            pose(pin.copy(curX = -1048577f)), pose(pin.copy(rotationRad = 4f)),
            valid.copyOf().also { it[6] = .5f }, valid.copyOf().also { it[7] = .5f },
            pose(pin.copy(depth = -11)), pose(pin.copy(depth = 11)),
        )) {
            assertNull(preview(bad), bad.take(9).toString())
            assertFalse(commit(bad), bad.take(9).toString())
        }
        val quad = floatArrayOf(16f, 24f, 176f, 24f, 176f, 56f, 16f, 56f)
        val grid = FloatArray(32) { i ->
            if (i % 2 == 0) 16f + (i / 2 % 4) * 160f / 3 else 24f + (i / 8) * 32f / 3
        }
        assertNull(preview(valid, quad = quad))
        assertFalse(commit(valid, quad = quad))
        assertNull(preview(valid, mesh = grid))
        assertFalse(commit(valid, mesh = grid))
        assertNull(preview(valid, mode = 2))
        assertFalse(commit(valid, mode = 2))
        assertNull(preview(valid, emptyArray()))
        assertNull(preview(valid, arrayOfNulls(2)))
        assertEquals(before, Core.info())
        assertContentEquals(source, pixels())
        assertNotNull(preview(valid))
        assertTrue(Core.setSelection(16, 24, 48, 32))
        val changed = Core.info()
        assertFalse(commit(valid))
        assertEquals(changed, Core.info())
        assertContentEquals(source, pixels())
    }
}
