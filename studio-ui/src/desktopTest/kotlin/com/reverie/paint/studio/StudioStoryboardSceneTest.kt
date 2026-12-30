// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioStoryboardSceneTest {
    private val cues = SrtStoryboard.parsePlainText("Dawn\nDeleted\nOpen sky")
    private val board = RasterStoryboard(cues, listOf(0, -1, 2), 12, 0, true)
    private val track = RasterTrack(0, listOf(RasterKeyframe(0, "a"), RasterKeyframe(2, "b")), lastHold = 2)
    private val timeline = RasterTimeline(12, 0, 3, 1, listOf(track), storyboard = board)
    private val edits = mutableListOf<TimelineEdit>()
    private val imports = mutableListOf<Pair<String?, String>>()
    private val exports = mutableListOf<Int>()
    private val state = StudioState().also { studio ->
        studio.document = StudioDocument(
            40, 50, listOf(StudioLayer(22, "Ink", true, false, 255), StudioLayer(88, "Dust", true, false, 255)),
            1, false, false, false,
        )
        studio.animation.timeline = timeline
        studio.animation.onEdit = { edits += it }
        studio.animation.onImportStoryboard = { text, name -> imports += text to name }
        studio.animation.onExportStoryboard = { exports += it }
    }

    private fun editor(width: Int = 820, height: Int = 620) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, { fail("Unexpected command") }, { fail("Unexpected selection") }, null) {}
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource, vararg args: Any) = activate(label(id, *args))

    private fun Panel.activate(value: String) {
        val node = control {
            it.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val button = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertFalse(SemanticsProperties.Disabled in button.config, value)
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun fileAndPasteAreAvailableBeforeTheFirstAnimationAndABadScriptCanBeCorrected() {
        state.animation.timeline = null
        editor(540, 350).use { panel ->
            panel.activate(Res.string.srt_import_title)
            panel.activate(Res.string.srt_choose_file)
            val name = label(Res.string.srt_layer_name)
            assertEquals(null to name, imports.single())
            panel.activate(Res.string.srt_import_title)
            panel.type("bad --> time")
            panel.activate(Res.string.srt_import_text_confirm)
            panel.text(label(Res.string.srt_error_invalid))
            assertEquals(1, imports.size)
            val script = "Clouds\nNight"
            panel.type(script)
            panel.activate(Res.string.srt_import_text_confirm)
            assertEquals(script to name, imports.last())
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun barFollowsExposureAndJumpTargetsTheScriptTrackFromAnotherLayer() {
        editor().use { panel ->
            panel.text(label(Res.string.storyboard_active, 1, 2))
            panel.activate("Dawn")
            panel.text("Open sky")
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == "Deleted" } == true
            })
            panel.activate("Open sky")
            assertEquals(TimelineEdit.Seek(2, 22), edits.single())
            state.animation.timeline = timeline.copy(current = 3)
            panel.settleDialog()
            panel.text(label(Res.string.storyboard_active, 2, 2))
            panel.text("Open sky")
        }
    }

    @Test fun editingAShotAndRemovingAReferenceAreDistinctFromDeletingADrawing() {
        editor().use { panel ->
            panel.activate(Res.string.storyboard_title)
            panel.activate(Res.string.storyboard_edit, 2)
            panel.type("Storm")
            panel.activate(Res.string.confirm)
            assertEquals(TimelineEdit.Caption(2, "Storm"), edits.single())
            state.animation.timeline = timeline.copy(
                storyboard = board.copy(cues = cues.dropLast(1) + cues.last().copy(text = "Storm")),
            )
            panel.settleDialog()
            panel.text("Storm")
            panel.activate(Res.string.storyboard_delete, 2)
            panel.activate(Res.string.cancel)
            assertEquals(1, edits.size)
            panel.activate(Res.string.storyboard_delete, 2)
            panel.activate(Res.string.srt_delete_cue_confirm)
            assertEquals(TimelineEdit.RemoveCaption(2), edits.last())
            panel.activate(Res.string.srt_remove_confirm)
            panel.text(label(Res.string.srt_remove_message))
            panel.activate(Res.string.srt_remove_confirm)
            assertEquals(TimelineEdit.ClearStoryboard, edits.last())
            assertEquals(3, edits.size)
        }
    }

    @Test fun splitAtTheCaretWaitsForTheNewKeyAndContinuesInTheRightHalf() {
        editor().use { panel ->
            panel.activate("Dawn")
            panel.activate(Res.string.storyboard_edit, 2)
            val input = panel.control { SemanticsActions.SetSelection in it && SemanticsActions.SetText in it }
            assertTrue(input.config[SemanticsActions.SetSelection].action?.invoke(4, 4, false) == true)
            panel.settleDialog()
            panel.activate(Res.string.storyboard_split)
            assertEquals(TimelineEdit.SplitCaption(2, "Open", " sky"), edits.single())
            val next = assertNotNull(SrtStoryboard.splitCue(cues, 2, "Open", " sky"))
            val extended = track.copy(frames = track.frames + RasterKeyframe(4, "c"), lastHold = 1)
            state.animation.timeline = timeline.copy(
                current = 4, last = 4, tracks = listOf(extended),
                storyboard = board.copy(cues = next, frames = listOf(0, -1, 2, 4)),
            )
            panel.settleDialog()
            panel.text(label(Res.string.storyboard_edit, 3))
            val field = panel.control { SemanticsActions.SetText in it }
            assertEquals("sky", field.config[SemanticsProperties.EditableText].text)
            assertEquals(TextRange(0), field.config[SemanticsProperties.TextSelectionRange])
            panel.type("Cloudy sky")
            panel.activate(Res.string.confirm)
            assertEquals(TimelineEdit.Caption(3, "Cloudy sky"), edits.last())
            assertEquals(2, edits.size)
        }
    }

    @Test fun aDetachedReferenceCanBeReadAndClearedButCannotBeSplitOrExported() {
        state.animation.timeline = timeline.copy(storyboard = board.copy(layer = null))
        editor().use { panel ->
            panel.activate(Res.string.storyboard_title)
            panel.text(label(Res.string.storyboard_read_only))
            panel.text("Open sky")
            val pdf = panel.text(label(Res.string.srt_pdf_export))
            assertTrue(generateSequence(pdf) { it.parent }.any { SemanticsProperties.Disabled in it.config })
            val edit = label(Res.string.storyboard_edit, 2)
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(edit) == true
            })
            panel.activate(Res.string.srt_remove_confirm)
            panel.activate(Res.string.srt_remove_confirm)
            assertEquals(TimelineEdit.ClearStoryboard, edits.single())
            assertTrue(exports.isEmpty())
        }
    }

    @Test fun compactDockStillOffersBothPdfPageLayouts() {
        editor(560, 340).use { panel ->
            for (choice in listOf(Res.string.srt_pdf_four, Res.string.srt_pdf_six)) {
                panel.activate(Res.string.storyboard_title)
                val bounds = panel.text(label(Res.string.srt_pdf_export)).boundsInRoot
                assertTrue(bounds.height > 8f && bounds.bottom <= 340f, bounds.toString())
                panel.activate(Res.string.srt_pdf_export)
                panel.activate(choice)
            }
            assertEquals(listOf(4, 6), exports)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun previewUsesTheRepeatedPhysicalExposureAndNeverModifiesTheFrameList() {
        val cyclic = timeline.copy(current = 1, cycles = listOf(AnimationCycle(1, 2, 2)))
        val image = ImageBitmap(16, 12)
        val preview = TimelinePreview(cyclic, List(4) { image })
        Panel(880, 690) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                TimelinePreviewDialog(state, preview, onDismiss = {}) { _, _ -> fail("Unexpected export") }
            }
        }.use { panel ->
            panel.text("Dawn")
            panel.activate(Res.string.flipbook_next)
            panel.text("Open sky")
            panel.activate(Res.string.flipbook_next)
            panel.text("Dawn")
            assertSame(timeline, state.animation.timeline)
            assertTrue(preview.frames.all { it === image })
            assertTrue(edits.isEmpty())
        }
    }
}
