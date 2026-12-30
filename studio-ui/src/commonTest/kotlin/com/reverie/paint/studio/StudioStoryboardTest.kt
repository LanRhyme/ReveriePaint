// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.reverie.paint.document.*
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioStoryboardTest {
    private val ink = StudioLayer(44, "Script", true, false, 255)
    private val other = StudioLayer(91, "Script 2", true, false, 255)
    private val doc = StudioDocument(100, 50, listOf(ink, other), 1, false, false, false)
    private val cues = listOf(
        SrtCue(0, 500, "Sky"), SrtCue(500, 1000, "Hidden"), SrtCue(1200, 2100, "Blue sky"),
    )
    private val board = RasterStoryboard(cues, listOf(2, -1, 7), 10, 0, singleFrame = true)
    private val track = RasterTrack(0, listOf(RasterKeyframe(2, "a"), RasterKeyframe(7, "b")), lastHold = 3)
    private val timeline = RasterTimeline(24, 2, 9, 3, listOf(track), storyboard = board)
    private val edits = mutableListOf<TimelineEdit>()
    private val state = StudioState().apply {
        document = doc
        animation.timeline = this@StudioStoryboardTest.timeline
        animation.onEdit = { edits += it }
    }

    private fun actions(snapshot: RasterTimeline = timeline): StoryboardActions {
        val reference = assertNotNull(snapshot.storyboard)
        return StoryboardActions(TimelineTools(state.document, snapshot), StoryboardShots(reference, snapshot))
    }

    @Test fun fileAndPasteImportsPassTheOriginalScriptAndChooseAUniqueTrackName() {
        val calls = mutableListOf<Pair<String?, String>>()
        state.animation.timeline = null
        assertFalse(state.importStoryboard("Script", "Script"))
        state.animation.onImportStoryboard = { text, name -> calls += text to name }
        assertFalse(state.importStoryboard("  \n", "Script"))
        assertTrue(state.importStoryboard(null, "Script"))
        val script = "   one\r\n\r\ntwo\n"
        assertTrue(state.importStoryboard(script, "Lines"))
        assertEquals(listOf(null to "Script 3", script to "Lines"), calls)
        state.busy = true
        assertFalse(state.importStoryboard(null, "Script"))
        assertEquals(2, calls.size)
        assertTrue(edits.isEmpty())
        assertNull(state.animation.timeline)
    }

    @Test fun pasteValidationPreservesTheDraftAndDistinguishesInputErrors() {
        val srt = "1\n00:00:00,000 --> 00:00:00,900\nRain"
        assertNull(storyboardPasteError("Clouds\n\nThunder"))
        assertNull(storyboardPasteError(srt))
        assertEquals(Res.string.srt_error_invalid, storyboardPasteError("bad --> timing"))
        assertEquals(Res.string.srt_error_invalid, storyboardPasteError("zero\u0000byte"))
        assertEquals(Res.string.srt_error_overlap, storyboardPasteError("$srt\n\n$srt"))
        assertEquals(Res.string.srt_error_large, storyboardPasteError("a\n".repeat(SrtStoryboard.MAX_CUES + 1)))
        assertEquals(Res.string.srt_error_large, storyboardPasteError("a".repeat(SrtStoryboard.MAX_BYTES + 1)))
    }

    @Test fun activeShotAndJumpUseResizedExposuresButEditsUseOriginalAssetIndices() {
        val plan = actions()
        assertEquals(listOf(0, 2), plan.list.indices)
        assertEquals(-1, plan.list.active(1))
        assertEquals(0, plan.list.active(2))
        assertEquals(0, plan.list.active(6))
        assertEquals(1, plan.list.active(9))
        assertEquals(-1, plan.list.active(10))
        assertEquals(TimelineEdit.Seek(7, 44), plan.seek(1))
        assertEquals(TimelineEdit.Caption(2, "Right"), plan.caption(1, "  Right  "))
        assertNull(plan.caption(1, "Blue sky"))
        assertNull(plan.caption(1, "   "))
        assertNull(plan.caption(1, "two\n  \nblocks"))
        assertEquals(TimelineEdit.RemoveCaption(2), plan.remove(1))
        assertNull(plan.remove(2))
        assertNull(plan.seek(-1))
        assertTrue(plan.source.dispatch(state, plan.seek(1)))
        assertEquals(TimelineEdit.Seek(7, 44), edits.single())
        assertEquals(1, state.document.active)
        val later = track.copy(frames = listOf(RasterKeyframe(2, "a"), RasterKeyframe(9, "b")))
        val changed = timeline.copy(last = 11, tracks = listOf(later))
        assertEquals(TimelineEdit.Seek(9, 44), actions(changed).seek(1))
        state.animation.timeline = changed
        assertFalse(plan.source.dispatch(state, plan.remove(1)))
    }

    @Test fun aSplitPreservesTheWordBoundaryAndAcceptsAnEmptyHalfButNotACutInsideAnEmoji() {
        val plan = actions()
        val value = TextFieldValue("Blue sky", TextRange(4))
        assertEquals(TimelineEdit.SplitCaption(2, "Blue", " sky"), plan.split(1, value))
        val right = value.copy(selection = TextRange(8))
        assertEquals(TimelineEdit.SplitCaption(2, "Blue sky", ""), plan.split(1, right))
        assertEquals(TimelineEdit.SplitCaption(2, "", "Blue sky"), plan.split(1, value.copy(selection = TextRange(0))))
        assertNull(plan.split(1, TextFieldValue("   ")))
        assertNull(plan.split(1, TextFieldValue("🌧", TextRange(1))))
        assertNull(plan.split(1, value.copy(composition = TextRange(2, 4))))
        assertNull(plan.split(2, value))
    }

    @Test fun returnSplitsOnceWhileShiftReturnAndCompositionBelongToTheEditor() {
        val value = TextFieldValue("Sun", TextRange(1))
        for (key in listOf(Key.Enter, Key.NumPadEnter)) {
            assertTrue(shouldSplitCaption(key, true, false, value))
            assertFalse(shouldSplitCaption(key, false, false, value))
            assertFalse(shouldSplitCaption(key, true, true, value))
            assertFalse(shouldSplitCaption(key, true, false, value.copy(composition = TextRange(0, 3))))
        }
        assertFalse(shouldSplitCaption(Key.Spacebar, true, false, value))
    }

    @Test fun detachedAndAmbiguousStoriesRemainReadableWithoutRiskingAShotOrPdfMismatch() {
        val detached = actions(timeline.copy(storyboard = board.copy(layer = null)))
        assertEquals("Blue sky", detached.list.cue(1)?.text)
        assertFalse(detached.canWrite)
        assertNull(detached.caption(1, "Changed"))
        assertFalse(detached.list.mapped)
        assertNull(detached.seek(0))
        val changed = timeline.copy(tracks = listOf(track.copy(frames = listOf(track.frames.first()))))
        val ambiguous = actions(changed)
        assertNull(ambiguous.seek(0))
        assertFalse(ambiguous.canRemove)
        assertFalse(ambiguous.canSplit)
        assertEquals(TimelineEdit.Caption(0, "Changed"), ambiguous.caption(0, "Changed"))
        state.animation.timeline = changed
        state.animation.onExportStoryboard = { fail("Cannot export a partial mapping") }
        assertFalse(ambiguous.export(state, 4))
        assertTrue(ambiguous.source.dispatch(state, TimelineEdit.ClearStoryboard))
        assertEquals(TimelineEdit.ClearStoryboard, edits.single())
    }

    @Test fun legacyTimestampsRemainAtTheImportRateAndDoNotAllowFrameRestructuring() {
        val old = board.copy(singleFrame = false, frames = emptyList())
        val timed = timeline.copy(storyboard = old)
        val plan = actions(timed)
        assertTrue(plan.canWrite)
        assertFalse(plan.canSplit)
        assertNull(plan.remove(1))
        assertEquals(TimelineEdit.Caption(1, "Edited"), plan.caption(1, "Edited"))
        assertEquals(-1, plan.list.active(11))
        assertEquals(TimelineEdit.Seek(12, 44), plan.seek(2))
        assertTrue(timed.hasStoryboardBinding(0))
        assertFalse(timed.protectsStoryboard(0))
        val reference = actions(timed.copy(storyboard = old.copy(layer = null)))
        assertFalse(reference.canWrite)
        assertEquals(TimelineEdit.Seek(12), reference.seek(2))
    }

    @Test fun aLockedOrInvisibleTargetDoesNotAcceptDestructiveCaptionEdits() {
        for (target in listOf(
            ink.copy(locked = true), ink.copy(visible = false), ink.copy(alphaLocked = true),
            ink.copy(node = LayerNode(maskEnabled = true, maskSelected = true)),
        )) {
            state.document = doc.copy(layers = listOf(target, other))
            val plan = actions()
            assertFalse(plan.canSplit)
            assertFalse(plan.canRemove)
            assertEquals(TimelineEdit.Seek(2, 44), plan.seek(0))
        }
    }

    @Test fun pdfRequiresAnIntactMappingFourOrSixPanelsAndTheOriginalSnapshot() {
        val plan = actions()
        val cells = mutableListOf<Int>()
        state.animation.onExportStoryboard = { cells += it }
        assertFalse(plan.export(state, 5))
        assertTrue(plan.export(state, 4))
        assertTrue(plan.export(state, 6))
        state.busy = true
        assertFalse(plan.export(state, 4))
        state.busy = false
        state.animation.timeline = timeline.copy(current = 4)
        assertFalse(plan.export(state, 4))
        assertEquals(listOf(4, 6), cells)
    }

    @Test fun theBoundTrackKeepsItsShotOrderWhileOtherTracksRetainNormalEditing() {
        val bound = TimelineTools(doc.copy(active = 0), timeline)
        assertTrue(bound.storyboardTrack)
        assertNull(bound.blank())
        assertNull(bound.duplicate())
        assertNull(bound.remove())
        assertNull(bound.transfer(1, copy = true))
        assertNull(bound.transfer(8, copy = false))
        assertNotNull(bound.transfer(5, copy = false))
        assertNotNull(bound.hold(2))
        assertNotNull(bound.tag(1))
        assertNotNull(bound.toggleOnion(0))
        assertNull(TimelineDrawings(bound).inbetween())
        assertNotNull(TimelineDrawings(bound).propagate(previous = false))
        assertEquals(Res.string.storyboard_protected, bound.markerRestriction(0))
        assertEquals(Res.string.storyboard_protected, TimelineMediaRequest(bound) { _, _, _ -> }.blocked)
        val otherLayer = TimelineTools(doc, timeline)
        assertNotNull(otherLayer.enable())
        assertNull(TimelineMediaRequest(otherLayer) { _, _, _ -> }.blocked)
        val regular = TimelineTools(doc.copy(active = 0), timeline.copy(storyboard = null))
        assertNotNull(regular.blank())
        assertNotNull(regular.duplicate())
        assertNotNull(regular.remove())
        assertNotNull(regular.transfer(8, copy = false))
    }

    @Test fun protectedBatchEditsMayRetimeShotsButMustNotReorderOrInsertKeys() {
        val times = listOf(0, 2, 4, 6)
        val keys = track.copy(frames = times.map { RasterKeyframe(it, "key$it") })
        val story = board.copy(cues = SrtStoryboard.parsePlainText("a\nb\nc\nd"), frames = times)
        val full = timeline.copy(first = 0, current = 2, tracks = listOf(keys), storyboard = story)
        val source = TimelineTools(doc.copy(active = 0), full)
        val batch = TimelineBatchTools(source, null, clipboard = true)
        assertNotNull(batch.edit(TimelineBatch.Copy))
        assertNotNull(batch.edit(TimelineBatch.RippleDuration, 3))
        for (action in listOf(
            TimelineBatch.Cut, TimelineBatch.Clear, TimelineBatch.Paste, TimelineBatch.RippleDelete,
        )) {
            assertNull(batch.edit(action))
        }
        val picked = TimelineSelection(44, keys, setOf(0, 4))
        val many = TimelineBatchTools(source, picked, clipboard = true)
        assertNull(many.edit(TimelineBatch.Delete))
        assertNull(many.edit(TimelineBatch.Duplicate))
        assertNull(many.edit(TimelineBatch.SetDuration, 1))
        assertNotNull(many.edit(TimelineBatch.SetDuration, 3))
        assertNotNull(many.edit(TimelineBatch.Shift, 2))
        assertNotNull(many.edit(TimelineBatch.AdjustExposure, 1))
    }

    @Test fun theBoundTrackUsesManualPaintingBeforeTheFirstShotOnlyOnItsOwnHost() {
        state.document = doc.copy(active = 0)
        state.animation.timeline = timeline.copy(current = 0)
        assertFalse(state.animation.manualKeyframes)
        assertFalse(state.canDraw())
        state.document = doc
        assertTrue(state.canDraw())
        state.document = doc.copy(active = 0)
        state.animation.timeline = timeline.copy(current = 3)
        assertTrue(state.canDraw())
        assertFalse(state.animation.manualKeyframes)
    }
}
