// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioMotionSceneTest {
    private val ink = StudioLayer(52, "Line", true, false, 255)
    private val first = LayerPose(0, px = 30f, py = 25f)
    private val last = first.copy(frame = 5, tx = 80f)
    private val timeline = RasterTimeline(12, 0, 5, 0, emptyList(), motion = mapOf(0 to listOf(first, last)))
    private val edits = mutableListOf<TimelineEdit>()
    private val previews = mutableListOf<LayerPose?>()
    private val state = StudioState().also {
        it.document = StudioDocument(100, 80, listOf(ink), 0, false, false, false)
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits += edit }
        it.animation.onMotionPreview = { id, pose, deliver ->
            assertEquals(ink.id, id)
            previews += pose
            deliver(ImageBitmap(10, 8), Point2D(30f, 25f))
        }
    }

    private fun panel(width: Int = 960, height: Int = 640) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, { fail("Unexpected $it") }, { fail("Unexpected layer edit $it") }, null) {}
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource, vararg args: Any) {
        val value = label(id, *args)
        val target = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val button = generateSequence(target) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertFalse(SemanticsProperties.Disabled in button.config, value)
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun aStaticDrawingStartsItsFirstKeyAtTheReportedContentCenterAndKeepsTheEditorOpen() {
        state.animation.timeline = null
        panel(610, 470).use { panel ->
            panel.activate(Res.string.anim_motion)
            panel.text(label(Res.string.anim_motion_start))
            assertEquals(1, previews.size)
            assertNull(previews.single())
            panel.activate(Res.string.anim_motion_add, 1)
            assertEquals(TimelineEdit.Motion(ink.id, listOf(first)), edits.single())
            state.animation.timeline = timeline.copy(last = 0, motion = mapOf(0 to listOf(first)))
            panel.settleDialog()
            panel.text(label(Res.string.anim_motion_delete, 1))
            panel.activate(Res.string.common_close)
            assertNull(state.animation.motionEditor)
            assertEquals(1, edits.size)
        }
    }

    @Test fun aMotionOnlyTimelineShowsDiamondsAndJumpsToPhysicalFramesWithoutAddingKeys() {
        state.animation.timeline = timeline.copy(current = 3)
        panel().use { panel ->
            for (frame in listOf(1, 6)) {
                val expected = label(Res.string.anim_motion_key, frame)
                panel.control { it.getOrNull(SemanticsProperties.StateDescription) == expected }
            }
            panel.activate(Res.string.anim_motion)
            panel.activate(Res.string.anim_motion_prev)
            panel.activate(Res.string.anim_motion_next)
            panel.type("19")
            panel.activate(Res.string.timeline_jump)
            val seeks = listOf<TimelineEdit>(TimelineEdit.Seek(0), TimelineEdit.Seek(5), TimelineEdit.Seek(18))
            assertEquals(seeks, edits.toList())
            assertFalse(previews.any { it != null })
        }
    }

    @Test fun customEasingIsAnExplicitEditOfOnlyTheOutgoingSegment() {
        panel().use { panel ->
            panel.activate(Res.string.anim_motion)
            panel.activate(Res.string.anim_motion_linear)
            panel.activate(Res.string.anim_motion_custom)
            panel.text(label(Res.string.anim_motion_curve_title))
            panel.activate(Res.string.anim_motion_curve_end)
            panel.activate(Res.string.common_cancel)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.anim_motion_linear)
            panel.activate(Res.string.anim_motion_custom)
            panel.activate(Res.string.common_apply)
            val updated = listOf(first.copy(ease = MotionEase.CUSTOM), last)
            assertEquals(TimelineEdit.Motion(ink.id, updated), edits.single())
        }
    }

    @Test fun deletingOneKeyAndClearingTheLastTrackEachNeedConfirmation() {
        panel(760, 490).use { panel ->
            panel.activate(Res.string.anim_motion)
            panel.activate(Res.string.anim_motion_delete, 1)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.common_delete)
            assertEquals(TimelineEdit.Motion(ink.id, listOf(last)), edits.single())
            panel.activate(Res.string.anim_motion_clear)
            panel.activate(Res.string.common_cancel)
            assertEquals(1, edits.size)
            panel.activate(Res.string.anim_motion_clear)
            panel.activate(Res.string.common_delete)
            assertEquals(TimelineEdit.Motion(ink.id, emptyList()), edits.last())
            assertEquals(2, edits.size)
        }
    }

    @Test fun changingTheDocumentWhileTheDeletePromptIsOpenCannotRetargetTheOperation() {
        panel().use { panel ->
            panel.activate(Res.string.anim_motion)
            panel.activate(Res.string.anim_motion_delete, 1)
            state.document = state.document.copy(layers = listOf(ink.copy(id = 87)))
            panel.settleDialog()
            assertNull(state.animation.motionEditor)
            assertTrue(edits.isEmpty())
        }
    }
}
