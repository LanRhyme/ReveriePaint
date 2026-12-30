// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.document.*
import com.reverie.paint.model.*
import kotlin.test.*

class StudioMotionTest {
    private val ink = StudioLayer(27, "Ink", true, false, 255)
    private val group = StudioLayer(49, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
    private val doc = StudioDocument(120, 80, listOf(ink, group), 0, false, false, false)
    private val first = LayerPose(2, px = 28f, py = 15f, ease = MotionEase.IN)
    private val last = first.copy(frame = 10, tx = 80f, angle = 360f)
    private val keys = listOf(first, last)
    private val raster = RasterTrack(0, listOf(RasterKeyframe(5)), lastHold = 4)
    private val timeline = RasterTimeline(12, 2, 10, 6, listOf(raster), motion = mapOf(0 to keys))
    private val state = StudioState().also {
        it.document = doc
        it.animation.timeline = timeline
    }

    private fun tools(document: StudioDocument = doc, snapshot: RasterTimeline? = timeline) =
        LayerMotionTools(TimelineTools(document, snapshot))

    @Test fun staticDocumentsStartWithAContentCenterAtZeroWithoutMakingARasterTrack() {
        val start = tools(snapshot = null)
        val pose = start.pose(Point2D(24f, 28f))
        assertEquals(LayerPose(0, px = 24f, py = 28f), pose)
        assertEquals(LayerPose(0, px = 60f, py = 40f), start.pose(Point2D(Float.NaN, -1f)))
        assertTrue(start.canSet)
        assertEquals(TimelineEdit.Motion(ink.id, listOf(pose)), start.set(pose))
        assertNull(start.set(pose.copy(frame = 1)))
        assertNull(start.set(pose.copy(scale = Float.NaN)))
        assertNull(start.remove(true))
        assertNull(start.source.track)
    }

    @Test fun groupsTextAlphaLockAndHiddenLayersRetainTheirSourcePixels() {
        val title = LayerNode(textItems = listOf(TypographyConfig(id = "a", text = "Caption")))
        val one = timeline.copy(tracks = emptyList(), backgroundLayer = 0)
        for (layer in listOf(ink.copy(visible = false, alphaLocked = true), ink.copy(node = title), group)) {
            val target = tools(doc.copy(layers = listOf(layer)), one)
            assertTrue(target.editable)
            assertEquals(layer.id, target.set(target.pose())?.layerId)
        }
        for (layer in listOf(
            ink.copy(locked = true), ink.copy(isBackground = true),
            ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true)),
            ink.copy(node = LayerNode(LayerKind.Fill)), ink.copy(node = LayerNode(LayerKind.Clone)),
        )) {
            val target = tools(doc.copy(layers = listOf(layer)))
            assertFalse(target.canSet)
            assertNull(target.remove(true))
        }
        val nested = doc.copy(layers = listOf(ink.copy(node = LayerNode(depth = 1)), group.copy(locked = true)))
        assertFalse(tools(nested).editable)
        assertFalse(tools(doc.copy(active = -1)).editable)
    }

    @Test fun seekingAndSamplingNeverInsertAnIntermediateKey() {
        val target = tools()
        assertFalse(target.keyed)
        assertEquals(2, target.previous)
        assertEquals(10, target.next)
        assertEquals(20f, target.pose().tx)
        assertEquals(90f, target.pose().angle)
        assertEquals(MotionEase.IN, target.pose().ease)
        assertEquals(keys, target.keys)
        assertNull(target.remove(false))
        val split = target.pose().copy(angle = 1280f)
        assertEquals(listOf(first, split, last), target.set(split)?.keys)
        val before = tools(snapshot = timeline.copy(current = 1))
        assertNull(before.previous)
        assertEquals(2, before.next)
        val after = tools(snapshot = timeline.copy(current = 70))
        assertNull(after.next)
        assertEquals(10, after.previous)
        assertEquals(last.copy(frame = 70), after.pose())
    }

    @Test fun keyCommandsAreScopedToThePublishedSnapshotCurrentTimeAndStableIdentity() {
        val edits = mutableListOf<TimelineEdit>()
        state.animation.onEdit = { edits += it }
        val target = tools()
        val edit = assertNotNull(target.set(target.pose()))
        assertFalse(target.source.dispatch(state, edit.copy(layerId = group.id)))
        assertFalse(target.source.dispatch(state, edit.copy(keys = listOf(first.copy(tx = 200f), last))))
        assertFalse(target.source.dispatch(state, edit.copy(keys = keys.reversed())))
        assertTrue(target.source.dispatch(state, edit))
        state.animation.timeline = timeline.copy(current = 4)
        assertFalse(target.source.dispatch(state, edit))
        assertEquals(edit, edits.single())
    }

    @Test fun aKeyCanBeUpdatedOrRemovedAtCapacityButCannotBeInserted() {
        val full = List(AnimationMotionModel.LIMIT) { first.copy(frame = it) }
        val snapshot = timeline.copy(current = 9, last = full.lastIndex, motion = mapOf(0 to full))
        val current = tools(snapshot = snapshot)
        assertTrue(current.keyed)
        assertTrue(current.canSet)
        assertNull(current.set(full[9]))
        assertEquals(full.size, current.set(full[9].copy(angle = 35f))?.keys?.size)
        assertEquals(full.size - 1, current.remove(false)?.keys?.size)
        assertFalse(tools(snapshot = snapshot.copy(current = full.size)).canSet)
    }

    @Test fun boundsIncludeMotionAndRasterHoldsAndRespectTheCycleBudget() {
        assertEquals(2..10, timeline.automaticRange())
        val alone = timeline.copy(tracks = emptyList())
        assertEquals(0..10, alone.automaticRange())
        assertEquals(1, alone.animatedLayerCount())
        assertEquals(1, timeline.animatedLayerCount())
        val mixed = timeline.copy(tracks = listOf(raster.copy(lastHold = 10)), motion = mapOf(1 to keys))
        assertEquals(2..14, mixed.automaticRange())
        assertEquals(2, mixed.animatedLayerCount())
        val far = timeline.copy(current = 10_001)
        assertTrue(tools(snapshot = far).canSet)
        val repeated = far.copy(cycles = listOf(AnimationCycle(6, 7, 2)))
        assertFalse(tools(snapshot = repeated).canSet)
        assertTrue(tools(snapshot = repeated.copy(customRange = true)).canSet)
        val end = first.copy(frame = 10_000)
        val endpoint = timeline.copy(last = end.frame, motion = mapOf(1 to listOf(first, end)))
        assertFalse(TimelineTools(doc, endpoint).fitsRange(0))
    }

    @Test fun aFinalMotionTrackProtectsReferencesUntilAnotherTrackExists() {
        val solo = timeline.copy(
            current = first.frame, tracks = emptyList(), motion = mapOf(0 to listOf(first)),
            storyboard = RasterStoryboard(SrtStoryboard.parsePlainText("Shot"), listOf(0), 12, null, true),
        )
        val protectedTrack = tools(snapshot = solo)
        assertNull(protectedTrack.remove(false))
        assertNull(protectedTrack.remove(true))
        val plain = solo.copy(storyboard = null)
        assertEquals(TimelineEdit.Motion(ink.id, emptyList()), tools(snapshot = plain).remove(false))
        val audio = plain.copy(audio = AudioTrackFixture().timeline.audio)
        assertTrue(tools(snapshot = audio).protectLast)
        state.animation.timeline = audio
        assertTrue(state.protectsLastTrack(setOf(0)))
        state.animation.timeline = solo.copy(motion = mapOf(0 to keys, 1 to listOf(last)))
        assertFalse(state.protectsLastTrack(setOf(0)))
        assertTrue(state.protectsLastTrack(setOf(0, 1)))
        assertNotNull(tools(snapshot = state.animation.timeline).remove(true))
        state.animation.timeline = timeline.copy(storyboard = solo.storyboard, motion = mapOf(1 to listOf(last)))
        assertFalse(state.protectsLastTrack(setOf(0)))
    }

    @Test fun nestedGroupRotationAndScaleAreInvertedBeforeDraggingLayerOrPivot() {
        val parent = LayerPose(6, tx = 12f, scale = 2f, angle = 90f, px = 0f, py = 0f)
        val root = parent.copy(ty = -6f, scale = .5f, angle = -90f)
        val nested = doc.copy(
            layers = listOf(ink.copy(node = LayerNode(depth = 2)), group.copy(node = group.node.copy(depth = 1)),
                group.copy(id = 51)),
        )
        val animated = timeline.copy(motion = mapOf(0 to keys, 1 to listOf(parent), 2 to listOf(root)))
        val target = tools(nested, animated)
        assertEquals(listOf(parent, root), target.parents)
        val view = MotionViewport(IntSize(120, 80), IntSize(360, 360), target.parents)
        val pose = target.pose().copy(scale = 1.8f)
        val origin = view.anchor(pose)
        val end = origin + Offset(26f, -17f)
        val moved = assertNotNull(view.drag(pose, origin, end, false))
        assertEquals(pose.px, moved.px)
        assertEquals(pose.py, moved.py)
        assertTrue((end - view.anchor(moved)).getDistance() < .001f)
        val pivoted = assertNotNull(view.drag(pose, origin, end, true))
        assertTrue((end - view.anchor(pivoted)).getDistance() < .001f)
        val point = Point2D(13f, 38f)
        assertTrue(pose.map(point).distanceTo(pivoted.map(point)) < .001f)
        val precise = pose.pivot(Point2D(-7f, 3.25f))
        assertTrue(pose.map(point).distanceTo(precise.map(point)) < .001f)
        assertNull(view.drag(pose, origin, Offset(Float.NaN, 0f), true))
    }

    @Test fun curveHandlesUseTheFullBezierPlaneAndDoNotMoveTheOtherHandle() {
        val graph = MotionCurvePlot(300f, 180f, 20f)
        val a = graph.move(MotionBezier.Default, true, Offset(320f, 0f))
        val b = graph.move(a, false, Offset(0f, 210f))
        assertTrue(b.valid())
        assertEquals(MotionBezier(1f, 1f, 0f, 0f), b)
        assertEquals(Offset(280f, 20f), graph.handle(b, true))
        assertEquals(Offset(20f, 160f), graph.handle(b, false))
        assertEquals(.5f, b.map(.5), .001f)
    }

    @Test fun previewCoalescesPointerSamplesAndDiscardsCallbacksAfterTheEditorCloses() {
        val requests = mutableListOf<LayerPose?>()
        val replies = mutableListOf<(ImageBitmap?, Point2D?) -> Unit>()
        val displayed = mutableListOf<Point2D?>()
        val queue = MotionPreviewQueue(ink.id, { id, pose, reply ->
            assertEquals(ink.id, id)
            requests += pose
            replies += reply
        }) { _, center -> displayed += center }
        queue.render(null)
        queue.render(first)
        queue.render(last)
        assertEquals(1, requests.size)
        replies.first()(null, Point2D(7f, 4f))
        assertEquals(listOf(null, last), requests.toList())
        assertTrue(displayed.isEmpty())
        replies.first()(null, null)
        replies.last()(null, Point2D(55f, 99f))
        assertEquals(listOf<Point2D?>(null), displayed.toList())
        queue.render(null)
        queue.close()
        replies.last()(null, Point2D(3f, 71f))
        queue.render(first)
        assertEquals(3, requests.size)
        assertEquals(1, displayed.size)
    }
}
