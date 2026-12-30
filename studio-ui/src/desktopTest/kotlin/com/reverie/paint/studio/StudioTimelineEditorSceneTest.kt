// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.TimelineAction.*
import com.reverie.paint.studio.TimelineEdit.Key
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelineEditorSceneTest {
    private val edits = mutableListOf<TimelineEdit>()
    private val layers = mutableListOf<LayerEdit>()
    private val commands = mutableListOf<Command>()
    private val timeline = RasterTimeline(
        120, 2, 9, 5,
        listOf(
            RasterTrack(0, listOf(RasterKeyframe(2, "a"), RasterKeyframe(8, "b")), lastHold = 2),
            RasterTrack(1, listOf(RasterKeyframe(4, "c"))),
        ),
    )
    private val state = StudioState().apply {
        document = StudioDocument(
            100, 150, listOf(StudioLayer(51, "Ink", true, false, 255), StudioLayer(73, "Light", true, false, 255)),
            0, false, false, false,
        )
        animation.onEdit = { edits.add(it) }
    }

    private fun editor(width: Int = 920, height: Int = 540) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, commands::add, layers::add) { fail("Changed layer animation display") }
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(id: StringResource) = activate(label(id))

    private fun Panel.activate(value: String) {
        val target = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val button = generateSequence(target) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun enableUsesActiveLayerAndEditorRoutesTrackTimeAndNavigationIndependently() {
        editor().use { panel ->
            panel.activate(Res.string.timeline_enable)
            assertEquals(Key(51, Enable, 0), edits.single())
            assertNull(state.animation.timeline)
            state.animation.timeline = timeline
            panel.settleDialog()
            panel.activate("Light")
            assertEquals(LayerEdit.Select(1), layers.single())
            panel.activate("Light · " + label(Res.string.timeline_key, 5))
            assertEquals(TimelineEdit.Seek(4, 73), edits.last())
            panel.activate(Res.string.timeline_blank)
            assertEquals(Key(51, Blank, 5), edits.last())
            panel.activate(Res.string.timeline_duplicate)
            assertEquals(Key(51, Duplicate, 5), edits.last())
            panel.activate(Res.string.flipbook_back)
            panel.activate(Res.string.flipbook_play)
            panel.activate(Res.string.flipbook_next)
            panel.activate(Res.string.timeline_export)
            assertEquals(
                listOf(Command.PreviousFrame, Command.PlayPause, Command.NextFrame, Command.Animation), commands,
            )
            assertEquals(0, state.document.active)
        }
    }

    @Test fun modalEditsUseOneBasedFrameNumbersAndWaitForConfirmation() {
        state.animation.timeline = timeline
        editor().use { panel ->
            panel.activate(label(Res.string.timeline_time, 6))
            panel.type("16")
            panel.activate(Res.string.confirm)
            assertEquals(TimelineEdit.Seek(15), edits.single())
            panel.activate(Res.string.timeline_transfer)
            panel.type("9")
            panel.text(label(Res.string.timeline_occupied))
            panel.type("7")
            panel.activate(Res.string.timeline_copy)
            assertEquals(Key(51, Copy, 2, 6), edits.last())
            panel.activate(Res.string.timeline_hold)
            panel.type("12")
            panel.activate(Res.string.common_apply)
            assertEquals(Key(51, Hold, 8, 12), edits.last())
            panel.activate(Res.string.timeline_tag)
            panel.activate(Res.string.timeline_tag_guide)
            panel.activate(Res.string.common_apply)
            assertEquals(Key(51, Tag, 2, 3), edits.last())
            panel.activate(Res.string.timeline_settings)
            panel.type("48")
            panel.activate(Res.string.timeline_custom)
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.Settings(48, 2, 9, true), edits.last())
            panel.activate(Res.string.timeline_delete)
            panel.activate(Res.string.cancel)
            assertEquals(5, edits.size)
            panel.activate(Res.string.timeline_delete)
            panel.activate(Res.string.common_delete)
            assertEquals(Key(51, Remove, 2), edits.last())
            assertSame(timeline, state.animation.timeline)
        }
    }

    @Test fun aNarrowDockShowsTheCurrentDrawingAndExposesNewKeyActions() {
        state.animation.timeline = timeline
        editor(360, 190).use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.timeline_time, 6))
            panel.activate(Res.string.timeline_blank)
            assertEquals(Key(51, Blank, 5), edits.single())
        }
    }

    @Test fun copyPromptAndProjectPreviewStayDistinctInShortWindows() {
        val frame = ImageBitmap(4, 3)
        val preview = TimelinePreview(timeline, List(8) { frame })
        var copied = false
        var exported: Pair<AnimationPlaybackMode, Int>? = null
        for (project in listOf(false, true)) {
            state.animation.mode = AnimationPlaybackMode.PING_PONG
            Panel(760, 480) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    TimelinePreviewDialog(
                        state, preview, onDismiss = {}, isProject = project, autoPlay = project,
                        onEditCopy = { copied = true },
                    ) { mode, fps -> exported = mode to fps }
                }
            }.use { panel ->
                panel.settleDialog()
                if (project) {
                    panel.text(label(Res.string.timeline_project, 2))
                    val copy = label(Res.string.timeline_edit_copy)
                    assertNull(panel.findControl {
                        it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == copy } == true
                    })
                    panel.activate(Res.string.flipbook_export)
                    assertEquals(AnimationPlaybackMode.PING_PONG to 120, exported)
                } else {
                    val button = panel.text(label(Res.string.timeline_edit_copy)).boundsInRoot
                    assertTrue(button.height > 10f && button.bottom < 480)
                    panel.activate(Res.string.timeline_edit_copy)
                    assertTrue(copied)
                }
            }
        }
    }
}
