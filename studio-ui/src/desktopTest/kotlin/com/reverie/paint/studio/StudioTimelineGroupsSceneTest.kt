// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelineGroupsSceneTest {
    private val ink = StudioLayer(41, "Ink", true, false, 255, node = LayerNode(depth = 1))
    private val color = ink.copy(id = 42, name = "Wash", opacity = 148)
    private val group = ink.copy(id = 43, name = "Folder", node = LayerNode(LayerKind.Group))
    private val single = ink.copy(id = 44, name = "Sky", node = LayerNode())
    private val timeline = RasterTimeline(
        12, 0, 7, 1, listOf(
            RasterTrack(0, listOf(RasterKeyframe(0), RasterKeyframe(4)), 4),
            RasterTrack(1, listOf(RasterKeyframe(2)), 5),
            RasterTrack(3, listOf(RasterKeyframe(0)), 8),
        ),
    )
    private val edits = mutableListOf<TimelineEdit>()
    private val layers = mutableListOf<LayerEdit>()
    private val state = StudioState().also {
        it.document = StudioDocument(110, 70, listOf(ink, color, group, single), 0, false, false, false)
        it.animation.timeline = timeline
        it.animation.onEdit = { edit -> edits.add(edit) }
    }
    private val animation = state.animation
    private val tools = TimelineTools(state.document, timeline)

    private fun editor(width: Int = 940) = Panel(width, 510) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, { fail("Unexpected command") }, { change ->
                layers += change
                state.document = state.document.copy(active = assertIs<LayerEdit.Select>(change).index)
            }, null) { fail("Changed the layer flipbook") }
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.target(value: String) = findControl {
        it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
            it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
    }

    private fun Panel.activate(id: StringResource) = activate(label(id))

    private fun Panel.activate(value: String, long: Boolean = false) {
        val target = assertNotNull(target(value), value)
        val action = if (long) SemanticsActions.OnLongClick else SemanticsActions.OnClick
        val button = generateSequence(target) { it.parent }.first { action in it.config }
        assertFalse(SemanticsProperties.Disabled in button.config, value)
        assertTrue(button.config[action].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun selectFoldReselectMenuAndChevronKeepTheGroupsRealLayerAndItsChildrenDistinct() {
        editor().use { panel ->
            panel.activate("Folder")
            assertEquals(LayerEdit.Select(2), layers.single())
            assertEquals(group, state.document.current)
            assertEquals(setOf(group.id), animation.collapsedGroups)
            assertNull(panel.target("Wash"))
            panel.activate("Folder")
            panel.activate(Res.string.tl_expand_group)
            assertNotNull(panel.target("Wash"))
            assertTrue(animation.collapsedGroups.isEmpty())
            panel.activate(Res.string.layer_collapse)
            assertEquals(setOf(group.id), animation.collapsedGroups)
            panel.activate(Res.string.layer_expand)
            assertEquals(1, layers.size)
            panel.activate("Wash")
            assertEquals(LayerEdit.Select(1), layers.last())
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun contextMenuAndSheetHideOnlyDescendantsAndExpansionRestoresBatchTargets() {
        tools.enterSelection(state)
        editor(350).use { panel ->
            panel.activate("Folder", long = true)
            panel.activate(Res.string.tl_collapse_group)
            assertEquals(ink, state.document.current)
            assertNull(animation.selection.forTrack(tools))
            assertTrue(layers.isEmpty())
            animation.viewMode = TimelineViewMode.XSHEET
            panel.settleDialog()
            assertNull(panel.target("Wash"))
            assertNotNull(panel.target("Sky"))
            panel.activate(Res.string.timeline_expand_groups)
            assertNotNull(panel.target("Wash"))
            panel.activate(Res.string.timeline_multi)
            panel.activate("Ink · " + label(Res.string.timeline_held, 6, 5))
            assertEquals(listOf(0, 4), animation.selection.forTrack(tools)?.ordered)
            assertEquals(TimelineEdit.Seek(4), edits.single())
            animation.viewMode = TimelineViewMode.TIMELINE
            panel.settleDialog()
            panel.activate("Ink · " + label(Res.string.timeline_key, 1))
            assertEquals(listOf(4), animation.selection.forTrack(tools)?.ordered)
            panel.activate(Res.string.timeline_to_layers)
            panel.activate(Res.string.common_apply)
            val edit = assertIs<TimelineEdit.FramesToLayers>(edits.last())
            assertEquals(ink.id, edit.layerId)
            assertEquals(listOf(4), edit.times)
        }
    }

    @Test fun sheetWithOnlyFoldedColumnsCanExpandWithoutLeavingForAnotherView() {
        assertTrue(tools.toggleGroup(state, 2))
        animation.timeline = timeline.copy(tracks = timeline.tracks.dropLast(1))
        animation.viewMode = TimelineViewMode.XSHEET
        editor(320).use { panel ->
            assertNull(panel.target("Wash"))
            panel.activate(Res.string.timeline_expand_groups)
            assertNotNull(panel.target("Ink"))
            assertNotNull(panel.target("Wash"))
            panel.activate("Wash", long = true)
            panel.activate(Res.string.timeline_to_layers)
            panel.text(label(Res.string.timeline_to_layers_count, color.name, 1))
            panel.activate(Res.string.common_apply)
            val edit = assertIs<TimelineEdit.FramesToLayers>(edits.single())
            assertEquals(color.id, edit.layerId)
            assertEquals(listOf(2), edit.times)
            assertEquals(ink, state.document.current)
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun collapsedKeysSeekTheGroupButThumbnailQueriesOnlyReachActualChildChannels() {
        assertTrue(tools.toggleGroup(state, 2))
        val requests = mutableListOf<ThumbnailKey>()
        val image = ImageBitmap(24, 24)
        animation.onThumbnail = { id, time, deliver ->
            requests += ThumbnailKey(id, time)
            deliver(TimelineThumbnail(image, false))
        }
        editor().use { panel ->
            panel.settleDialog()
            assertEquals(
                setOf(ThumbnailKey(41, 0), ThumbnailKey(41, 4), ThumbnailKey(42, 2), ThumbnailKey(44, 0)),
                requests.toSet(),
            )
            panel.activate("Folder · " + label(Res.string.timeline_key, 3))
            assertEquals(TimelineEdit.Seek(2, group.id), edits.single())
            assertTrue(layers.isEmpty())
            assertSame(timeline, animation.timeline)
        }
    }
}
