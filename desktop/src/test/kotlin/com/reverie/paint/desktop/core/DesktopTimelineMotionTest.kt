// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionBezier
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.Point2D
import kotlin.test.*

class DesktopTimelineMotionTest {
    private val ink = LayerInfo(0, "Ink", true, 255)
    private val folder = ink.copy(name = "Folder", node = LayerNode(LayerKind.Group))
    private val red = 0xffff0000.toInt()
    private val green = 0xff00ff00.toInt()
    private val blue = 0xff0000ff.toInt()
    private val origin = LayerPose(0, px = .5f, py = .5f)
    private val slide = listOf(origin, origin.copy(frame = 3, tx = 3f))
    private val row = intArrayOf(red, 0, 0, 0)
    private val uuid = "{D72B16A0-3970-4A22-89CC-3A44138A1F61}"

    @AfterTest fun close() = Core.closeDocument()

    private fun single(width: Int = 4, height: Int = 1, pixels: IntArray = row, host: LayerInfo = ink) {
        assertTrue(Core.replaceDocument(width, height, listOf(host), arrayOf(pixels), 0))
    }

    private fun set(keys: List<LayerPose>, index: Int = 0): Boolean {
        val doc = Core.info()
        return Core.setTimelineMotion(doc.revision, doc.layers[index].id, keys)
    }

    private fun timeline() = assertNotNull(Core.timeline())
    private fun read(index: Int = 0, mask: Boolean = false) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also { assertTrue(Core.readLayer(index, it, mask)) }
    }
    private fun frame(time: Int? = null) = Core.info().let { doc ->
        IntArray(doc.width * doc.height).also {
            if (time == null) assertTrue(Core.render(it))
            else assertTrue(Core.renderTimelineAt(time, it, doc.width, doc.height))
        }
    }

    @Test fun staticDrawingCanStartMotionAndScrubWithoutChangingTilesOrCreatingHistory() {
        single()
        val original = Core.info()
        val keys = slide.toMutableList()
        assertTrue(set(keys))
        keys.clear()
        val animated = Core.info()
        val layer = animated.layers.single()
        assertNotNull(layer.uuid)
        assertEquals(original.undoCount + 1, animated.undoCount)
        val source = timeline()
        assertEquals(RasterTimeline(12, 0, 3, 0, emptyList(), motion = mapOf(0 to slide)), source)
        for (time in listOf(2, 1, 0, 3)) {
            val expected = IntArray(4).also { it[time] = red }
            assertContentEquals(expected, frame(time))
            assertTrue(Core.seekTimeline(time))
            assertContentEquals(expected, frame())
            assertContentEquals(row, read())
            assertEquals(animated, Core.info())
            assertSame(source.motion[0], timeline().motion[0])
        }
        assertFalse(Core.setTimelineMotion(original.revision, layer.id, emptyList()))
        assertTrue(set(slide))
        assertEquals(animated, Core.info())
        assertTrue(Core.undo())
        assertNull(Core.timeline())
        assertNull(Core.info().layers.single().uuid)
        assertContentEquals(row, frame())
        assertTrue(Core.redo())
        assertEquals(source.copy(current = 3), timeline())
        assertEquals(layer.uuid, Core.info().layers.single().uuid)
        assertTrue(set(emptyList()))
        assertNull(Core.timeline())
        assertEquals(layer.uuid, Core.info().layers.single().uuid)
        assertContentEquals(row, frame())
        assertTrue(Core.undo())
        assertContentEquals(intArrayOf(0, 0, 0, red), frame())
    }

    @Test fun detachedPreviewUsesOnlyTheCurrentPoseWhileKeepingPlayheadSelectionsAndRedo() {
        single()
        assertTrue(set(slide))
        assertTrue(Core.seekTimeline(1))
        assertTrue(Core.setSelection(0, 0, 1, 1))
        assertTrue(Core.addLayer("Temporary"))
        assertTrue(Core.undo())
        val doc = Core.info()
        val before = timeline()
        val id = doc.layers.single().id
        val target = IntArray(4)
        assertEquals(Point2D(.5f, .5f), Core.motionCenter(id))
        assertTrue(Core.renderMotionPreview(doc.revision, id, null, target, 4, 1))
        assertContentEquals(intArrayOf(0, red, 0, 0), target)
        val moved = origin.copy(frame = 1, tx = 3f)
        assertTrue(Core.renderMotionPreview(doc.revision, id, moved, target, 4, 1))
        assertContentEquals(intArrayOf(0, 0, 0, red), target)
        assertFalse(Core.renderMotionPreview(doc.revision - 1, id, moved, target, 4, 1))
        assertFalse(Core.renderMotionPreview(doc.revision, id, origin, target, 4, 1))
        assertFalse(Core.renderMotionPreview(doc.revision, id, moved, IntArray(3), 4, 1))
        assertEquals(doc, Core.info())
        assertEquals(before, timeline())
        assertContentEquals(intArrayOf(0, red, 0, 0), frame())
        assertTrue(Core.redo())
        assertEquals("Temporary", Core.info().layers.last().name)
    }

    @Test fun fractionalMotionInterpolatesPremultipliedCoverageWithoutHiddenRgb() {
        single(pixels = intArrayOf(red, 0x000000ff, 0, 0))
        assertTrue(set(listOf(origin.copy(tx = .5f))))
        val half = 0x80ff0000.toInt()
        assertContentEquals(intArrayOf(half, half, 0, 0), frame())
        assertContentEquals(frame(), frame(20))
        val reduced = IntArray(2)
        assertTrue(Core.renderTimelineAt(17, reduced, 2, 1))
        assertContentEquals(intArrayOf(half, 0), reduced)
        val outside = origin.copy(tx = -1e6f, ty = 1e6f, px = -1e6f, py = 1e6f, angle = 9f, scale = .01f)
        assertTrue(set(listOf(outside)))
        assertContentEquals(IntArray(4), frame())
        assertEquals(red, read()[0])
    }

    @Test fun multipleTurnsUsePixelCentresAndTheLeftKeyOwnsHoldAndCustomEasing() {
        val dot = IntArray(9).also { it[1] = red }
        single(3, 3, dot)
        val pivot = origin.copy(px = 1.5f, py = 1.5f)
        assertTrue(set(listOf(pivot, pivot.copy(frame = 8, angle = 720f))))
        val clockwise = IntArray(9).also { it[5] = red }
        assertContentEquals(clockwise, frame(1))
        assertContentEquals(dot, frame(4))
        assertContentEquals(clockwise, frame(5))
        assertContentEquals(dot, frame(100))

        val wide = IntArray(9).also { it[0] = green }
        single(9, 1, wide)
        val custom = origin.copy(ease = MotionEase.CUSTOM, curve = MotionBezier(0f, 1f, 0f, 1f))
        val end = origin.copy(frame = 8, tx = 8f)
        assertTrue(set(listOf(custom, end)))
        assertContentEquals(IntArray(9).also { it[7] = green }, frame(1))
        assertEquals(listOf(custom, end), timeline().motion[0])
        assertTrue(set(listOf(origin.copy(ease = MotionEase.HOLD), end)))
        assertContentEquals(wide, frame(7))
        assertContentEquals(IntArray(9).also { it[8] = green }, frame(8))
    }

    @Test fun childAndGroupMasksPrecedeTheirLocalTransformsThenClippingAndOpacityApplyOnce() {
        val layers = listOf(
            ink.copy(node = LayerNode(depth = 2, maskEnabled = true)),
            folder.copy(node = LayerNode(LayerKind.Group, depth = 1, maskEnabled = true)),
            folder.copy(node = LayerNode(LayerKind.Group, passThrough = true), opacity = 128),
            ink.copy(node = LayerNode(alpha = LayerAlpha.Clip)),
        )
        val source = intArrayOf(green, red, 0, 0, 0)
        val planes = arrayOf(source, intArrayOf(), intArrayOf(), intArrayOf(0, 0, 0, blue, red))
        val masks = arrayOf(intArrayOf(-1, 0, 0, 0, 0), intArrayOf(0, -1, 0, 0, 0), null, null)
        assertTrue(Core.replaceDocument(5, 1, layers, planes, 0, masks))
        val step = listOf(origin.copy(tx = 1f))
        assertTrue(set(step, 0))
        assertTrue(set(step, 1))
        assertTrue(set(step, 2))
        assertContentEquals(intArrayOf(0, 0, 0, 0x800000ff.toInt(), 0), frame())
        assertContentEquals(frame(), frame(0))
        assertContentEquals(source, read())
        assertContentEquals(masks[0], read(mask = true))
        assertContentEquals(masks[1], read(1, true))
        assertEquals(Point2D(.5f, .5f), Core.motionCenter(Core.info().layers[0].id))
        assertNull(Core.motionCenter(Core.info().layers[1].id))
        assertFalse(Core.editNode(1, NodeAction.FlattenGroup))
        assertFalse(Core.editNode(2, NodeAction.Ungroup))
        assertTrue(Core.setLayerVisible(3, false))
        assertContentEquals(intArrayOf(0, 0, 0, 0x8000ff00.toInt(), 0), frame())
    }

    @Test fun temporalLayersAndStaticDrawingsMoveIndependentlyThroughoutAHeldExposure() {
        val layers = listOf(ink.copy(uuid = uuid), ink)
        val animated = RasterTrack(0, listOf(RasterKeyframe(2), RasterKeyframe(6)), lastHold = 3)
        val moving = listOf(origin.copy(frame = 1), origin.copy(frame = 4, tx = 3f))
        val overlay = listOf(origin.copy(frame = 10, tx = -1f))
        val source = RasterTimeline(24, 1, 10, 2, listOf(animated), motion = mapOf(0 to moving, 1 to overlay))
        val last = intArrayOf(blue, 0, 0, 0)
        val still = intArrayOf(0, green, 0, 0)
        assertTrue(Core.replaceTimeline(
            4, 1, layers, arrayOf(IntArray(4), still), 0, arrayOfNulls(2), emptyList(), emptyArray(),
            source, read = { if (it.time == 2) row else last },
        ))
        assertEquals(source, timeline())
        assertEquals(uuid, Core.info().layers[0].uuid)
        assertContentEquals(intArrayOf(green, red, 0, 0), frame())
        assertContentEquals(intArrayOf(green, 0, red, 0), frame(3))
        assertContentEquals(intArrayOf(green, 0, 0, blue), frame(8))
        assertContentEquals(intArrayOf(green, 0, 0, 0), frame(1))
        assertTrue(Core.seekTimeline(3))
        assertContentEquals(frame(3), frame())
        assertContentEquals(row, IntArray(4).also { assertTrue(Core.readTimelineKey(0, 2, it)) })
        assertContentEquals(last, IntArray(4).also { assertTrue(Core.readTimelineKey(0, 6, it)) })
        assertContentEquals(still, read(1))
        assertTrue(set(emptyList(), 0))
        assertEquals(2..10, timeline().let { it.first..it.last })
        assertTrue(set(emptyList(), 1))
        assertEquals(2..8, timeline().let { it.first..it.last })
    }

    @Test fun stagedRenderAdvancesMotionWithoutUploadingAnotherPlaneAndDoesNotReplaceTheEditor() {
        single()
        val old = Core.info()
        val layers = listOf(ink.copy(uuid = uuid))
        val motion = mapOf(0 to slide)
        assertTrue(Core.withTimelineRenderer(4, 1, layers, arrayOf(row), 0, arrayOfNulls(1), motion) {
            val out = IntArray(4)
            for (time in listOf(3, 1, 2, 0, 2)) {
                assertTrue(Core.renderTimelineFrame(intArrayOf(), emptyArray(), out, 4, 1, time))
                assertContentEquals(IntArray(4).also { it[time] = red }, out)
            }
            assertFalse(Core.renderTimelineFrame(intArrayOf(), emptyArray(), out, 4, 1, -1))
            assertFalse(set(slide))
        })
        assertEquals(old, Core.info())
        assertContentEquals(row, frame())
        val onlyMotion = RasterTimeline(30, 0, 3, 2, emptyList(), motion = motion)
        assertTrue(Core.replaceTimeline(
            4, 1, layers, arrayOf(row), 0, arrayOfNulls(1), emptyList(), emptyArray(),
            onlyMotion, read = { fail("No raster keys") },
        ))
        assertEquals(uuid, Core.info().layers.single().uuid)
        assertEquals(onlyMotion, timeline())
        assertContentEquals(intArrayOf(0, 0, red, 0), frame())
    }

    @Test fun movesPreserveIdentityDuplicatesAreIndependentAndDeleteRestoresWithUndo() {
        single(host = ink.copy(uuid = uuid))
        assertTrue(set(slide))
        val source = Core.info().layers.single()
        assertTrue(Core.duplicateLayer(0, "Copy"))
        assertEquals(mapOf(0 to slide), timeline().motion)
        assertNull(Core.info().layers[1].uuid)
        assertFalse(Core.mergeDown(1))
        assertTrue(Core.moveLayer(0, 1))
        assertEquals(source.id, Core.info().layers[1].id)
        assertEquals(source.uuid, Core.info().layers[1].uuid)
        assertEquals(mapOf(1 to slide), timeline().motion)
        assertTrue(Core.removeLayer(1))
        assertNull(Core.timeline())
        assertTrue(Core.undo())
        assertEquals(mapOf(1 to slide), timeline().motion)
        assertTrue(Core.redo())
        assertNull(Core.timeline())
    }

    @Test fun canvasTransformsMapPivotsAndVectorsTogetherAndRejectUnrepresentableStretch() {
        val dot = IntArray(12).also { it[5] = green }
        single(4, 3, dot)
        val key = origin.copy(tx = 1f, ty = -1f, angle = 90f, px = 1.5f, py = 1.5f)
        assertTrue(set(listOf(key)))
        fun pose() = timeline().motion.getValue(0).single()
        val before = Core.info()
        assertContentEquals(IntArray(12).also { it[2] = green }, frame())
        assertFalse(Core.resizeImage(8, 3, true))
        assertEquals(before, Core.info())
        assertEquals(key, pose())
        assertTrue(Core.flipCanvas(true))
        assertEquals(key.copy(px = 2.5f, tx = -1f, angle = -90f), pose())
        assertContentEquals(IntArray(12).also { it[1] = green }, frame())
        assertTrue(Core.undo())
        assertTrue(Core.rotateCanvas(true))
        assertEquals(key.copy(ty = 1f), pose())
        assertContentEquals(IntArray(12).also { it[8] = green }, frame())
        assertTrue(Core.undo())
        assertTrue(Core.resizeImage(8, 6, true))
        assertEquals(key.copy(px = 3f, py = 3f, tx = 2f, ty = -2f), pose())
        assertTrue(Core.resizeCanvas(10, 9, 1, 2))
        assertEquals(key.copy(px = 4f, py = 5f, tx = 2f, ty = -2f), pose())
        assertTrue(Core.cropCanvas(1, 2, 8, 6))
        assertEquals(key.copy(px = 3f, py = 3f, tx = 2f, ty = -2f), pose())
        assertTrue(set(listOf(key.copy(px = 1e6f))))
        val extreme = Core.info()
        assertFalse(Core.resizeCanvas(9, 6, 1, 0))
        assertEquals(extreme, Core.info())
        assertEquals(1e6f, pose().px)
    }

    @Test fun hiddenAndAlphaLockedLayersCanMoveButLocksBackgroundAndSelectedMasksBlockEdits() {
        single(host = ink.copy(visible = false, alphaLocked = true))
        assertTrue(set(slide))
        assertContentEquals(IntArray(4), frame(2))
        assertTrue(Core.setLayerVisible(0, true))
        assertContentEquals(intArrayOf(0, 0, red, 0), frame(2))
        assertTrue(Core.setLayerLocked(0, true))
        assertFalse(set(emptyList()))
        assertEquals(slide, timeline().motion[0])
        val tree = listOf(
            ink.copy(isBackground = true), ink.copy(node = LayerNode(depth = 1)),
            folder.copy(locked = true), ink.copy(node = LayerNode(LayerKind.Clone, argument = 1)),
            ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true)),
        )
        val masks = arrayOfNulls<IntArray>(tree.size).apply { this[4] = IntArray(4) { -1 } }
        val planes = arrayOf(IntArray(4), row, intArrayOf(), intArrayOf(), row)
        assertTrue(Core.replaceDocument(4, 1, tree, planes, 4, masks))
        val before = Core.info()
        for (index in tree.indices) assertFalse(set(slide, index), "host $index")
        assertEquals(before, Core.info())
        assertNull(Core.timeline())
    }

    @Test fun malformedTracksOrOverBudgetImportsCannotReplaceTheCurrentDocument() {
        single()
        val before = Core.info()
        for (keys in listOf(
            slide.reversed(), listOf(origin, origin), listOf(origin.copy(px = Float.NaN)),
            listOf(origin.copy(scale = .001f)), listOf(origin.copy(frame = 10001)),
            listOf(origin.copy(curve = MotionBezier(x1 = -1f))),
            List(AnimationMotionModel.LIMIT + 1) { origin.copy(frame = it) },
        )) assertFalse(set(keys))
        val full = List(AnimationMotionModel.LIMIT) { origin.copy(frame = it) }
        val layers = List(AnimationMotionModel.MAX_TOTAL_KEYS / full.size + 1) { ink }
        val oversized = layers.indices.associateWith { full }
        assertFalse(Core.withTimelineRenderer(
            1, 1, layers, Array(layers.size) { intArrayOf(red) }, 0, arrayOfNulls(layers.size), oversized,
        ) { fail("The staged motion budget was exceeded") })
        for (motion in listOf(mapOf(0 to emptyList<LayerPose>()), mapOf(1 to slide), mapOf(0 to slide.reversed()))) {
            val invalid = RasterTimeline(12, 0, 3, 0, emptyList(), motion = motion)
            assertFalse(Core.replaceTimeline(
                4, 1, listOf(ink), arrayOf(row), 0, arrayOfNulls(1), emptyList(), emptyArray(),
                invalid, read = { fail("No frame should be read") },
            ))
        }
        assertEquals(before, Core.info())
        assertContentEquals(row, frame())
    }

    @Test fun movingGroupCompositesExternalCloneAndSpatialAdjustmentBeforeApplyingItsTransform() {
        val width = 131
        val height = 139
        val size = width * height
        val layers = listOf(
            ink.copy(visible = false),
            ink.copy(node = LayerNode(LayerKind.Clone, depth = 1, argument = 0)),
            ink.copy(node = LayerNode(LayerKind.Adjustment, depth = 1, argument = LayerAdjustment.Gaussian.encode())),
            folder,
        )
        val stripe = IntArray(size) { if (it / width in 60..69 && it % width in 40..80) green else 0 }
        val planes = arrayOf(stripe, intArrayOf(), intArrayOf(), intArrayOf())
        assertTrue(Core.replaceDocument(width, height, layers, planes, 3))
        val expected = frame()
        assertTrue(expected.any { it != 0 })
        assertTrue(set(listOf(origin.copy(tx = 7f, ty = -3f)), 3))
        val shifted = IntArray(size)
        for (y in 0 until height - 3) {
            expected.copyInto(shifted, y * width + 7, (y + 3) * width, (y + 4) * width - 7)
        }
        assertContentEquals(shifted, frame())
        assertContentEquals(shifted, frame(0))
        assertContentEquals(stripe, read())
    }

    @Test fun liveDamageFollowsTheProjectedDabAndNeverBakesItIntoTheSourcePlane() {
        val width = 180
        val height = 20
        single(width, height, IntArray(width * height))
        assertTrue(set(listOf(origin.copy(tx = 130f))))
        val source = 10 * width + 10
        val moved = source + 130
        assertEquals(0, frame()[moved])
        assertTrue(Core.beginStroke(10f, 10f, 1f, red, 8f, Core.ROUND))
        val live = frame()
        assertEquals(0, live[source])
        assertNotEquals(0, live[moved])
        assertTrue(Core.endStroke())
        assertContentEquals(live, frame())
        val raw = read()
        assertEquals(0, raw[moved])
        assertEquals(live[moved], raw[source])
        assertTrue(Core.undo())
        assertEquals(0, frame()[moved])
        assertTrue(Core.redo())
        assertContentEquals(live, frame())
    }
}
