// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.AnimationPlaybackMode.*
import kotlin.test.*

class StudioFlipbookTest {
    private fun document(vararg visible: Boolean) = StudioDocument(
        32, 48,
        visible.mapIndexed { index, show -> StudioLayer(index + 1L, "Layer", show, false, 255) },
        0, false, false, false,
    )

    @Test fun sequenceSkipsHiddenArtAndDoesNotPinTheWrongLayer() {
        val layers = document(true, true, false, true)
        assertEquals(FrameSequence(listOf(0, 1, 3), -1), FrameSequence.from(layers, false))
        assertEquals(FrameSequence(listOf(1, 3), 0), FrameSequence.from(layers, true))
        assertEquals(
            FrameSequence(listOf(1, 2), -1), FrameSequence.from(document(false, true, true), true),
        )
        assertEquals(FrameSequence(listOf(0), -1), FrameSequence.from(document(true, false), true))
        assertFalse(FrameSequence.from(document(false, false), false).playable)
    }

    @Test fun onlyVisibleDrawingsBecomeNeighborsAndPinnedPaperCannotBeAGhost() {
        val doc = document(true, true, false, true, true).copy(active = 3)
        val display = FrameDisplay(FrameMode.ONION, pin = true)
        assertEquals(1, display.destination(doc, Command.PreviousFrame))
        assertEquals(4, display.destination(doc, Command.NextFrame))
        assertNull(display.destination(doc.copy(active = 1), Command.PreviousFrame))
        assertNull(display.destination(doc.copy(active = 4), Command.NextFrame))
        assertEquals(
            FrameProjection(3, 0, 30, listOf(OnionFrame(1, 160), OnionFrame(4, 160))),
            display.projection(doc),
        )
        assertNull(display.projection(doc.copy(active = 0)))
        assertNull(display.projection(doc.copy(active = 2)))
        assertNull(display.projection(document()))
        assertNull(FrameDisplay().projection(doc))
        assertEquals(emptyList(), display.copy(mode = FrameMode.CURRENT).projection(doc)?.ghosts)
    }

    @Test fun playbackBoundsSkipPinnedAndHiddenLayersEvenWhenTheCurrentLayerIsOutsideTheSequence() {
        val state = StudioState()
        state.flipbook.display = FrameDisplay(pin = true)
        state.document = document(true, false, true, true, false)
        val view = state.flipbook.display
        assertEquals(2, view.destination(state.document, Command.FirstFrame))
        assertEquals(3, view.destination(state.document, Command.LastFrame))
        assertTrue(state.available(Command.PlayPause))
        state.document = state.document.copy(active = 3)
        assertFalse(state.available(Command.LastFrame))
        assertTrue(state.available(Command.FirstFrame))
        state.document = document(true, false, true).copy(active = 2)
        assertFalse(state.available(Command.PlayPause))
        assertTrue(state.available(Command.Animation))
        assertFalse(state.available(Command.FirstFrame))
        assertFalse(state.available(Command.LastFrame))
        state.document = document(false, false)
        assertFalse(state.available(Command.CyclePlayback))
        assertFalse(state.available(Command.FirstFrame))
    }

    @Test fun fainterReferencesArePaintedBehindNearOnesInBothDirections() {
        val doc = document(true, true, true, true, true).copy(active = 2)
        val display = FrameDisplay(FrameMode.ONION, onion = OnionSettings(previous = 2, next = 2))
        assertEquals(
            listOf(OnionFrame(0, 80), OnionFrame(4, 80), OnionFrame(1, 160), OnionFrame(3, 160)),
            display.projection(doc)?.ghosts,
        )
    }

    @Test fun pingPongExportReflectsThePlaybackSequenceWithNoDoubleHold() {
        val frames = FrameSequence(listOf(2, 4, 5, 6), 1)
        assertEquals(listOf(2, 4, 5, 6), frames.playbackOrder(ONCE))
        assertEquals(listOf(2, 4, 5, 6), frames.playbackOrder(LOOP))
        val expected = listOf(2, 4, 5, 6, 5, 4)
        assertEquals(expected, frames.playbackOrder(PING_PONG))
        val cursor = PlaybackCursor(frames.layers.size)
        repeat(2) {
            for (frame in expected) {
                assertEquals(frame, frames.layers[cursor.position])
                cursor.advance(PING_PONG)
            }
        }
    }

    @Test fun scrubPausesAndOnceModeCanReplayFromTheStart() {
        val cursor = PlaybackCursor(3)
        cursor.jump(-2)
        assertFalse(cursor.playing)
        assertEquals(0, cursor.position)
        cursor.toggle(ONCE)
        repeat(3) { cursor.advance(ONCE) }
        assertEquals(2, cursor.position)
        assertFalse(cursor.playing)
        cursor.toggle(ONCE)
        assertEquals(0, cursor.position)
        assertTrue(cursor.playing)
        assertFalse(PlaybackCursor(1).playing)
        val options = FlipbookOptions()
        options.setSpeed(0)
        assertEquals(1, options.fps)
        options.setSpeed(300)
        assertEquals(30, options.fps)
    }
}
