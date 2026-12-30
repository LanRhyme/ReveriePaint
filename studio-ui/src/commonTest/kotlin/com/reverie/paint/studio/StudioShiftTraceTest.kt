// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.document.*
import com.reverie.paint.model.Point2D
import kotlin.test.*

class StudioShiftTraceTest {
    private val ink = StudioLayer(31, "Ink", true, false, 255)
    private val wash = StudioLayer(44, "Wash", true, false, 255)
    private val document = StudioDocument(120, 80, listOf(ink, wash), 0, false, false, false)
    private val a = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(6), RasterKeyframe(8)))
    private val b = RasterTrack(1, listOf(RasterKeyframe(4)), onion = true)
    private val timeline = RasterTimeline(12, 0, 8, 6, listOf(a, b))
    private val toggles = mutableListOf<Boolean>()
    private val state = StudioState().also {
        it.document = document
        it.viewport.resize(640, 480, document.width, document.height)
        it.animation.timeline = timeline
        it.animation.onEdit = { fail("A reference must not edit the document") }
        it.animation.onShiftTrace = { active -> toggles += active }
        it.animation.onShiftFrame = { _, _, _ -> fail("Rendering belongs to the canvas") }
    }
    private val animation get() = state.animation

    @Test fun previewSuppressesPinnedAndGlobalOnionWithoutChangingPreferences() {
        for (show in listOf(true, false)) {
            animation.onionSkin = show
            val before = assertNotNull(animation.projection(document))
            assertTrue(state.toggleShiftTrace())
            assertNull(animation.projection(document))
            assertEquals(show, animation.onionSkin)
            assertTrue(state.toggleShiftTrace())
            assertEquals(before, animation.projection(document))
        }
        assertEquals(listOf(true, false, true, false), toggles)
        assertSame(timeline, animation.timeline)
    }

    @Test fun enteringPicksAnAvailableSideAndReturningKeepsBothOffsetsUntilDocumentReset() {
        animation.timeline = timeline.copy(current = 0)
        assertTrue(state.toggleShiftTrace())
        assertEquals(ShiftTraceTarget.NEXT, animation.shiftTrace.target)
        animation.shiftTrace = animation.shiftTrace.adjust(20f, 10f).copy(
            gestureMode = ShiftTraceGestureMode.MOVE_CANVAS,
        )
        assertTrue(state.toggleShiftTrace())
        animation.timeline = timeline.copy(current = 8)
        assertTrue(state.toggleShiftTrace())
        assertEquals(ShiftTraceTarget.PREV, animation.shiftTrace.target)
        assertEquals(ShiftTraceGestureMode.ALIGN_FRAME, animation.shiftTrace.gestureMode)
        assertEquals(Point2D(20f, 10f), animation.shiftTrace.next.translation)
        animation.shiftTrace = animation.shiftTrace.adjust(-3f, -8f)
        state.document = document.copy(active = 1)
        assertEquals(Point2D(-3f, -8f), animation.shiftTrace.previous.translation)
        assertEquals(ShiftTraceFrames(4, null), state.shiftFrames())
        animation.clearShiftTrace()
        assertEquals(ShiftTraceState(), animation.shiftTrace)
        assertEquals(listOf(true, false, true), toggles)
    }

    @Test fun disabledProviderStaticRoleMissingNeighborsAndCapturedInkCannotEnterAlignment() {
        val request = animation.onShiftFrame
        animation.onShiftFrame = null
        assertFalse(state.toggleShiftTrace())
        animation.onShiftFrame = request
        state.document = document.copy(active = 1)
        animation.timeline = timeline.copy(backgroundLayer = 1)
        assertFalse(state.toggleShiftTrace())
        animation.timeline = timeline.copy(current = 4)
        assertFalse(state.toggleShiftTrace())
        state.document = document
        state.keyboard.down(StudioTool.Brush)
        assertFalse(state.toggleShiftTrace())
        state.keyboard.up()
        assertTrue(toggles.isEmpty())
        assertTrue(state.toggleShiftTrace())
        state.document = document.copy(active = 1)
        assertNull(state.shiftGesture())
        assertTrue(state.toggleShiftTrace())
        assertEquals(listOf(true, false), toggles)
    }

    @Test fun inverseCanvasTransformKeepsPointerDeltasInDocumentPixelsAcrossBothMirrorAxes() {
        assertTrue(state.toggleShiftTrace())
        val view = state.viewport
        view.zoom(true)
        view.pan(70f, -30f)
        view.rotateQuarter(true)
        view.mirror()
        val drag = assertNotNull(state.shiftGesture())
        val from = view.docToScreen(Offset(16f, 27f))
        val to = view.docToScreen(Offset(20f, 24f))
        val before = view.view
        drag.move(from, to, 12f, 1.2f)
        val aligned = animation.shiftTrace.previous
        assertEquals(4f, aligned.translation.x, .001f)
        assertEquals(-3f, aligned.translation.y, .001f)
        assertEquals(-12f, aligned.rotation)
        assertEquals(1.2f, aligned.scale, .001f)
        assertEquals(ShiftTransform(), animation.shiftTrace.next)
        assertEquals(before, view.view)
        view.mirror(vertical = true)
        drag.move(to, to, rotation = 12f)
        assertEquals(0f, animation.shiftTrace.previous.rotation)
    }

    @Test fun switchingTheLayerSideTimeOrModeRejectsCapturedMovesWithoutStartingANewGesture() {
        assertTrue(state.toggleShiftTrace())
        val drag = assertNotNull(state.shiftGesture())
        val base = animation.shiftTrace
        state.document = document.copy(active = 1)
        drag.wheel(-1f, rotate = false)
        state.document = document
        animation.timeline = timeline.copy(current = 7)
        drag.move(Offset.Zero, Offset(40f, 20f))
        animation.timeline = timeline
        assertEquals(base, animation.shiftTrace)
        animation.shiftTrace = base.copy(target = ShiftTraceTarget.NEXT)
        drag.wheel(-2f, rotate = true)
        assertEquals(ShiftTransform(), animation.shiftTrace.next)
        animation.shiftTrace = base.copy(gestureMode = ShiftTraceGestureMode.MOVE_CANVAS)
        assertNull(state.shiftGesture())
        drag.move(Offset.Zero, Offset(40f, 40f))
        assertEquals(ShiftTransform(), animation.shiftTrace.previous)
        animation.timeline = null
        assertFalse(animation.tracing)
    }

    @Test fun eachSideCoalescesRevisionsAndRejectsLateOrRepeatedCallbacks() {
        val callbacks = mutableListOf<(ImageBitmap?) -> Unit>()
        val slot = ShiftReference(31, 8) { layer, time, ready ->
            assertEquals(31L, layer)
            assertEquals(8, time)
            callbacks += ready
        }
        slot.refresh(1)
        slot.refresh(2)
        slot.refresh(3)
        assertEquals(1, callbacks.size)
        callbacks[0](null)
        callbacks[0](null)
        assertEquals(2, callbacks.size)
        assertNull(slot.image)
        callbacks[1](null)
        slot.refresh(3)
        assertEquals(2, callbacks.size)
        slot.refresh(4)
        callbacks[2](null)
        slot.refresh(5)
        slot.refresh(6)
        slot.close()
        callbacks[3](null)
        slot.refresh(7)
        assertEquals(4, callbacks.size)
        assertNull(slot.image)
    }
}
