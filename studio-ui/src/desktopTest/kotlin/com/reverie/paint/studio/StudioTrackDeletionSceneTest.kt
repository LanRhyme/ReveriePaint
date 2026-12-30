// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTrackDeletionSceneTest {
    private val ink = StudioLayer(41, "Ink", true, false, 255)
    private val wash = StudioLayer(62, "Wash", true, false, 255)
    private val track = RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(6)))
    private val timeline = RasterTimeline(12, 0, 6, 3, listOf(track))
    private val board = RasterStoryboard(
        SrtStoryboard.parsePlainText("One\nTwo"), listOf(0, 6), 12, 0, singleFrame = true,
    )
    private val layers = mutableListOf<LayerEdit>()
    private val edits = mutableListOf<TimelineEdit>()
    private val state = StudioState().also {
        it.document = StudioDocument(60, 40, listOf(ink, wash), 0, false, false, false)
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits += edit }
    }

    private fun panel(layerPanel: Boolean = false) = Panel(if (layerPanel) 440 else 760, 590) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            TrackDeletionDialog(state)
            if (layerPanel) StudioLayers(state, { fail("Unexpected $it") }, layers::add)
            else StudioTimeline(state, { fail("Unexpected $it") }, layers::add, null) {}
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource) = activate(label(id))

    private fun Panel.activate(value: String) {
        fun matches(config: SemanticsConfiguration): Boolean =
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true ||
                config.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true

        // A confirmation can use the same text as its title. Choose the button in the topmost dialog.
        val root = generateSequence(control(::matches)) { it.parent }.last()
        fun button(node: SemanticsNode): SemanticsNode? {
            if (matches(node.config)) {
                val action = generateSequence(node) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
                if (action != null) return action
            }
            return node.children.asReversed().firstNotNullOfOrNull(::button)
        }
        val target = assertNotNull(button(root), value)
        assertFalse(SemanticsProperties.Disabled in target.config, value)
        assertTrue(target.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun layerPanelDeletesTheOwningKeyAndClearsTheScriptWithoutRemovingEitherTrack() {
        panel(layerPanel = true).use { panel ->
            panel.activate(Res.string.layer_more_types)
            panel.activate(Res.string.timeline_delete)
            panel.text(label(Res.string.timeline_delete_key_message, ink.name, 1))
            assertTrue(layers.isEmpty())
            panel.activate(Res.string.timeline_delete)
            assertEquals(LayerEdit.Remove(0), layers.single())
            state.animation.timeline = timeline.copy(storyboard = board)
            panel.settleDialog()
            panel.activate(Res.string.layer_more_types)
            panel.activate(Res.string.timeline_clear)
            panel.text(label(Res.string.timeline_clear_cel_message, ink.name, 4))
            panel.activate(Res.string.timeline_clear)
            assertEquals(listOf<LayerEdit>(LayerEdit.Remove(0), LayerEdit.Remove(0)), layers)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun trackMenuCancellationAndConfirmationRequireDifferentRequests() {
        panel().use { panel ->
            panel.activate("Ink")
            panel.activate(Res.string.anim_delete_track_confirm)
            panel.text(label(Res.string.anim_delete_track_title))
            panel.activate(Res.string.cancel)
            assertNull(state.animation.pendingDeletion)
            assertTrue(edits.isEmpty())
            panel.activate("Ink")
            panel.activate(Res.string.anim_delete_track_confirm)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.anim_delete_track_confirm)
            assertEquals(TimelineEdit.DeleteTrack(ink.id), edits.single())
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun deletingAGroupIsBlockedUntilAnotherTrackCanRetainItsScript() {
        val group = StudioLayer(79, "Group", true, false, 255, node = LayerNode(LayerKind.Group))
        state.document = state.document.copy(
            layers = listOf(ink.copy(node = LayerNode(depth = 1)), group, wash), active = 1,
        )
        state.animation.timeline = timeline.copy(storyboard = board)
        panel().use { panel ->
            panel.activate("Group")
            panel.text(label(Res.string.timeline_keep_last_track))
            assertNull(state.animation.pendingDeletion)
        }
        state.animation.timeline = timeline.copy(storyboard = board, tracks = listOf(track, track.copy(layer = 2)))
        panel(layerPanel = true).use { panel ->
            panel.activate(Res.string.layer_more_types)
            panel.activate(Res.string.anim_delete_track_confirm)
            panel.text(label(Res.string.anim_delete_track_title))
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.anim_delete_track_confirm)
            assertEquals(TimelineEdit.DeleteTrack(group.id), edits.single())
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun deletingMarkedDrawingsStillUsesOneBranchEditAfterTheWholeTrackWarning() {
        val light = ink.copy(id = 83, name = "Light")
        state.document = state.document.copy(layers = listOf(ink, wash, light))
        state.markedLayerIds = setOf(wash.id, light.id)
        panel(layerPanel = true).use { panel ->
            panel.activate(Res.string.layer_batch_delete)
            panel.text(label(Res.string.timeline_delete_branches, "Light\nWash"))
            assertTrue(layers.isEmpty())
            panel.activate(Res.string.timeline_delete_tracks)
            assertEquals(LayerEdit.Branches(0, listOf(1, 2), NodeAction.DeleteBranches), layers.single())
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun manualSupportTrackBeforeItsFirstKeyShowsShotIsolationInsteadOfAReadOnlyWarning() {
        state.document = state.document.copy(active = 1)
        state.animation.manualKeyframes = true
        state.animation.onManualKeyframes = { fail("A storyboard must not change the preference") }
        state.animation.timeline = timeline.copy(
            storyboard = board, tracks = listOf(track, RasterTrack(1, listOf(RasterKeyframe(6)))),
        )
        panel().use { panel ->
            panel.text(label(Res.string.timeline_storyboard_auxiliary))
            assertTrue(state.canDraw())
            val hidden = board.copy(frames = listOf(-1, -1))
            state.animation.timeline = state.animation.timeline?.copy(storyboard = hidden)
            panel.settleDialog()
            panel.text(label(Res.string.timeline_before_first))
            assertFalse(state.canDraw())
        }
    }
}
