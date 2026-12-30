// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.CameraKey
import kotlin.test.*

class StudioTimelineCameraTest {
    private val timeline = RasterTimeline(
        fps = 24, first = 3, last = 8, current = 5, customRange = true,
        tracks = listOf(RasterTrack(0, listOf(RasterKeyframe(0, "one.png")), lastHold = 9)),
    )

    @Test fun aPoseCanBeKeyedOnAHoldWithoutChangingItsDrawingOrPlaybackRange() {
        val start = CameraKey(0)
        val end = CameraKey(10, 120f, -60f, 3f, -90f)
        val source = timeline.copy(camera = listOf(start, end))
        val expected = CameraKey(5, 60f, -30f, 2f, -45f)
        assertEquals(expected, source.cameraPose())
        assertFalse(source.hasCameraKey(5))
        val edit = assertNotNull(source.setCameraKey(expected))
        assertEquals(listOf(start, expected, end), edit.keys)
        val keyed = source.copy(camera = edit.keys)
        assertTrue(keyed.hasCameraKey(5))
        assertNull(keyed.setCameraKey(expected))
        assertEquals(listOf(3), keyed.changeTimes())
        assertContentEquals(source.playbackTimes(), keyed.playbackTimes())
        assertEquals(source.camera, keyed.removeCameraKey(5)?.keys)
        assertNull(source.removeCameraKey(5))
        assertEquals(listOf(start, end), source.camera)
    }

    @Test fun identityIsARealKeyAndRemovingTheLastOneClearsOnlyTheCamera() {
        val pose = timeline.cameraPose()
        assertEquals(CameraKey(5), pose)
        val keyed = timeline.copy(camera = assertNotNull(timeline.setCameraKey(pose)).keys)
        assertNull(keyed.cameraAt(5))
        assertTrue(keyed.hasCameraKey(5))
        assertEquals(TimelineEdit.Camera(emptyList()), keyed.removeCameraKey(5))
        assertEquals(timeline, keyed.copy(camera = emptyList()))
    }

    @Test fun editingAtCapacityRetainsImportedComponentsOutsideTheSliderRange() {
        val limit = AnimationCameraModel.MAX_KEYS
        val source = timeline.copy(camera = List(limit) { CameraKey(it, -1900f, 5000f, 7f, -360f) })
        val changed = source.cameraPose().copy(rotDeg = 45f)
        val updated = assertNotNull(source.setCameraKey(changed))
        assertEquals(limit, updated.keys.size)
        assertEquals(CameraKey(5, -1900f, 5000f, 7f, 45f), updated.keys[5])
        assertEquals(-360f, source.camera[5].rotDeg)
        assertNull(source.copy(current = limit).setCameraKey(CameraKey(limit)))
        assertNull(source.setCameraKey(CameraKey(6)))
        assertNull(source.setCameraKey(CameraKey(5, tx = Float.NaN)))
        assertNull(source.setCameraKey(CameraKey(5, scale = 0f)))
        assertNull(source.setCameraKey(CameraKey(5, rotDeg = Float.POSITIVE_INFINITY)))
    }

    @Test fun disablingTheLensKeepsKeysAndDoesNotChangeTheDrawingOrSurviveClosingTheProject() {
        val state = StudioState().apply {
            document = StudioDocument(160, 100, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
        }
        val edits = mutableListOf<TimelineEdit>()
        val source = timeline.copy(camera = listOf(CameraKey(5, scale = 2f)))
        state.animation.onEdit = { edits.add(it) }
        state.animation.timeline = source
        val tools = TimelineTools(state.document, source)
        val original = state.document
        state.animation.cameraEnabled = false
        assertSame(source, state.animation.timeline)
        assertTrue(edits.isEmpty())
        state.animation.timeline = source.copy(current = 7)
        assertFalse(state.animation.cameraEnabled)
        assertFalse(tools.dispatch(state, source.removeCameraKey(5)))
        assertTrue(edits.isEmpty())
        state.animation.timeline = null
        assertTrue(state.animation.cameraEnabled)
        assertSame(original, state.document)
    }

    @Test fun theViewfinderInvertsRotationZoomAndPanAroundTheDocumentCenter() {
        val identity = CameraFraming(200, 100, CameraKey(3))
        assertEquals(Offset(100f, 50f), identity.focus)
        assertEquals(Offset.Zero, identity.corners.first())
        assertEquals(Offset(200f, 100f), identity.corners[2])
        val framing = CameraFraming(200, 100, CameraKey(3, 20f, -10f, 2f, 90f))
        assertEquals(Offset(95f, 40f), framing.focus)
        assertEquals(
            listOf(Offset(70f, 90f), Offset(70f, -10f), Offset(120f, -10f), Offset(120f, 90f)),
            framing.corners,
        )
    }

    @Test fun aCycleRepeatsCameraMotionEvenWhenEveryExposureUsesTheSameDrawing() {
        val source = timeline.copy(
            camera = listOf(CameraKey(0), CameraKey(10, tx = 100f)),
            cycles = listOf(AnimationCycle(4, 5, 3)),
        )
        val playback = TimelinePlayback(source)
        val positions = List(playback.cursor.count) { index ->
            playback.cursor.jump(index)
            assertNotNull(source.cameraAt(playback.time)).tx
        }
        val expected = listOf(30f, 40f, 50f, 40f, 50f, 40f, 50f, 60f, 70f, 80f)
        assertEquals(expected.size, positions.size)
        expected.forEachIndexed { i, tx -> assertEquals(tx, positions[i], .0001f) }
    }
}
