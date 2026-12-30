// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.*
import com.reverie.paint.studio.TimelineBatch.*
import com.reverie.paint.studio.TimelineEdit.Batch
import kotlin.test.*

class StudioTimelineBatchTest {
    private val ink = StudioLayer(41, "Ink", true, false, 255)
    private val color = StudioLayer(83, "Color", true, false, 255)
    private val document = StudioDocument(12, 18, listOf(ink, color), 0, false, false, false)
    private fun track(vararg keys: Int) = RasterTrack(0, keys.map { RasterKeyframe(it, "cel") }, lastHold = 2)
    private val timeline = RasterTimeline(12, 2, 13, 3, listOf(track(2, 4, 8, 12)))
    private val tools = TimelineTools(document, timeline)
    private val selection = TimelineSelectionState()

    private fun batch() = TimelineBatchTools(tools, selection.forTrack(tools), clipboard = true)

    private fun selectPair() {
        selection.enter(tools)
        selection.toggle(tools, 9)
        assertEquals(listOf(2, 8), selection.forTrack(tools)?.ordered)
    }

    @Test fun holdsSelectTheirOwnerOnceAndInversionStaysOnThisTrack() {
        assertEquals((0..10).toList(), TimelineBatch.entries.map { it.code })
        selectPair()
        selection.toggle(tools, 0)
        selection.toggle(tools, 11)
        assertEquals(listOf(2), selection.forTrack(tools)?.ordered)
        selection.all(tools, invert = true)
        assertEquals(listOf(4, 8, 12), selection.forTrack(tools)?.ordered)
        selection.all(tools)
        assertTrue(batch().deletesAll)
        assertEquals(Batch(41, Delete, listOf(2, 4, 8, 12)), batch().edit(Delete))
        selection.all(tools, invert = true)
        assertTrue(assertNotNull(selection.forTrack(tools)).ordered.isEmpty())
        assertNull(batch().edit(Delete))
        assertNull(batch().edit(Duplicate))
        selection.exit()
        assertNull(selection.forTrack(tools))
    }

    @Test fun clipboardUsesTheOwningKeyWhilePasteAndClearAddressTheActualCell() {
        val actions = batch()
        for (command in listOf(Copy, Cut, RippleDelete)) {
            assertEquals(Batch(41, command, listOf(2)), actions.edit(command))
        }
        for (command in listOf(Clear, Paste)) {
            assertEquals(Batch(41, command, listOf(3)), actions.edit(command))
        }
        assertFalse(actions.occupied)
        assertEquals(2, actions.duration)
        assertNull(actions.edit(RippleDuration, 2))
        assertNull(actions.edit(RippleDuration, 0))
        assertNull(actions.edit(RippleDuration, 10_001))
        assertEquals(Batch(41, RippleDuration, listOf(2), 7), actions.edit(RippleDuration, 7))
        val paper = TimelineTools(document.copy(active = 1), timeline)
        assertNull(TimelineBatchTools(paper, null, false).edit(Paste))
        assertEquals(Batch(83, Paste, listOf(3)), TimelineBatchTools(paper, null, true).edit(Paste))
        val first = TimelineTools(document.copy(active = 1), timeline.copy(current = 0))
        assertTrue(TimelineBatchTools(first, null, true).occupied)
        assertNull(TimelineBatchTools(first, null, true).edit(Copy))
        val active = TimelineTools(document, timeline.copy(current = 2))
        assertTrue(TimelineBatchTools(active, null, true).occupied)
    }

    @Test fun readOnlySourcesCanBeCopiedButMasksAndInvalidKeysAreNotClipboardTargets() {
        for (layer in listOf(ink.copy(locked = true), ink.copy(visible = false))) {
            val source = TimelineTools(document.copy(layers = listOf(layer, color)), timeline)
            val actions = TimelineBatchTools(source, null, true)
            assertNotNull(actions.edit(Copy))
            for (command in listOf(Cut, Clear, Paste, RippleDelete)) assertNull(actions.edit(command))
        }
        val mask = ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true))
        val target = TimelineTools(document.copy(layers = listOf(mask, color)), timeline)
        for (command in TimelineBatch.entries) assertNull(TimelineBatchTools(target, null, true).edit(command))
        val before = TimelineBatchTools(TimelineTools(document, timeline.copy(current = 0)), null, true)
        assertNull(before.edit(Copy))
        assertNull(before.edit(RippleDelete))
        assertNotNull(before.edit(Paste))
    }

    @Test fun unsafeOffsetsOverlapsAndExtraProtectionKeysAreRejected() {
        selectPair()
        val actions = batch()
        assertNull(actions.edit(Shift, -3))
        assertNull(actions.edit(Shift, 0))
        assertNotNull(actions.edit(Shift, -2))
        assertNull(actions.edit(AdjustExposure, 0))
        assertNull(actions.edit(SetDuration, 2))
        assertNull(actions.edit(SetDuration, 10))
        assertNotNull(actions.edit(SetDuration, 7))
        assertNull(actions.edit(Duplicate, 4))
        assertNull(actions.edit(Cut))
        val almostFull = RasterTrack(0, List(4095) { RasterKeyframe(if (it == 0) 0 else it + 3, "key") })
        val atHold = TimelineTools(document, timeline.copy(current = 1, tracks = listOf(almostFull)))
        assertNull(TimelineBatchTools(atHold, null, true).edit(Clear))
        assertNotNull(TimelineBatchTools(atHold, null, true).edit(Paste))
    }

    @Test fun successfulCommandsRetargetTheSelectionToPublishedKeys() {
        fun verify(action: TimelineBatch, value: Int, updated: RasterTrack, expected: List<Int>) {
            selectPair()
            val edit = assertNotNull(batch().edit(action, value))
            val result = timeline.copy(tracks = listOf(updated))
            selection.applied(edit, result)
            assertEquals(expected, selection.forTrack(TimelineTools(document, result))?.ordered)
        }
        verify(Shift, 1, track(3, 4, 9, 12), listOf(3, 9))
        verify(AdjustExposure, 1, track(2, 5, 9, 14), listOf(2, 9))
        verify(SetDuration, 7, track(2, 5, 9, 12), listOf(2, 9))
        verify(Duplicate, 0, track(2, 4, 8, 12, 18, 22), listOf(12, 18))
    }

    @Test fun rejectedAndStaleCommandsLeaveSelectionAndProjectUntouched() {
        val state = StudioState()
        state.document = document
        state.animation.timeline = timeline
        val requests = mutableListOf<TimelineEdit>()
        state.animation.onEdit = { requests += it }
        val selected = state.animation.selection
        selected.enter(tools)
        val actions = TimelineBatchTools(tools, selected.forTrack(tools), false)
        val request = assertNotNull(actions.edit(Delete))
        assertTrue(actions.dispatch(state, request))
        assertEquals(listOf(2), selected.forTrack(tools)?.ordered)
        selected.all(tools)
        assertFalse(actions.dispatch(state, request))
        state.animation.batchApplied(request)
        assertEquals(listOf(2, 4, 8, 12), selected.forTrack(tools)?.ordered)
        state.document = document.copy(active = 1)
        assertNull(selected.forTrack(tools))
        assertFalse(actions.dispatch(state, request))
        assertEquals(request, requests.single())
        state.document = document
        selected.enter(tools)
        state.animation.batchApplied(request)
        assertNull(selected.forTrack(tools))
    }
}
