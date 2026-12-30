// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.TimelineEdit.Batch
import com.reverie.paint.studio.TimelineEdit.Key
import com.reverie.paint.studio.TimelineEdit.Seek
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioTimelineViewsSceneTest {
    private val edits = mutableListOf<TimelineEdit>()
    private val timeline = RasterTimeline(
        12, 0, 8, 4,
        listOf(
            RasterTrack(0, listOf(RasterKeyframe(2, tag = 1), RasterKeyframe(6)), lastHold = 3),
            RasterTrack(1, listOf(RasterKeyframe(0)), lastHold = 7),
        ),
    )
    private val state = StudioState().apply {
        document = StudioDocument(
            120, 80, listOf(StudioLayer(51, "Ink", true, false, 255), StudioLayer(73, "Wash", true, false, 255)),
            0, false, false, false,
        )
        animation.timeline = timeline
        animation.onEdit = { edits.add(it) }
    }

    private fun editor(width: Int = 940, height: Int = 530) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, { fail("Unexpected command") }, { fail("Unexpected layer change") }) {
                fail("Changed layer flipbook")
            }
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.activate(value: String, long: Boolean = false) {
        val target = control {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
        }
        val action = if (long) SemanticsActions.OnLongClick else SemanticsActions.OnClick
        val button = generateSequence(target) { it.parent }.first { action in it.config }
        assertTrue(button.config[action].action?.invoke() == true, value)
        settleDialog()
    }

    @Test fun switchViewsSeekAnExposureThenUseTailActionsWithoutRepositioningThePlayhead() {
        editor().use { panel ->
            panel.activate(label(Res.string.anim_view_xsheet))
            assertEquals(TimelineViewMode.XSHEET, state.animation.viewMode)
            panel.activate("Wash · " + label(Res.string.timeline_held, 5, 1))
            assertEquals(Seek(4, 73), edits.single())
            panel.activate(label(Res.string.anim_view_flipbook))
            panel.activate(label(Res.string.timeline_card, "Ink", 7, 3))
            assertEquals(Seek(6), edits.last())
            panel.activate(label(Res.string.timeline_add_tail_frame))
            assertEquals(Key(51, TimelineAction.Blank, 9), edits.last())
            panel.activate(label(Res.string.timeline_copy_tail_frame))
            assertEquals(Key(51, TimelineAction.Copy, 6, 9), edits.last())
            panel.activate(label(Res.string.anim_view_timeline))
            assertEquals(TimelineViewMode.TIMELINE, state.animation.viewMode)
            assertEquals(4, edits.size)
            assertSame(timeline, state.animation.timeline)
        }
    }

    @Test fun longPressUsesTheClickedCardRatherThanTheCurrentExposure() {
        state.animation.viewMode = TimelineViewMode.FLIPBOOK
        editor().use { panel ->
            panel.activate(label(Res.string.timeline_card, "Ink", 7, 3), long = true)
            panel.text(label(Res.string.timeline_frame_target, "Ink", 7))
            panel.activate(label(Res.string.timeline_copy))
            assertEquals(Batch(51, TimelineBatch.Copy, listOf(6)), edits.single())
            assertEquals(4, state.animation.timeline?.current)
        }
    }

    @Test fun narrowDocksWithoutAPreviewProviderStillOfferTrackSelectionAndEmptyStates() {
        state.animation.viewMode = TimelineViewMode.FLIPBOOK
        editor(335, 190).use { panel ->
            panel.activate(label(Res.string.timeline_card, "Ink", 3, 4))
            assertEquals(Seek(2), edits.single())
            panel.activate(label(Res.string.timeline_pick_track))
            panel.activate("Wash")
            assertEquals(Seek(4, 73), edits.last())
            state.animation.viewMode = TimelineViewMode.XSHEET
            panel.settleDialog()
            val held = "Wash · " + label(Res.string.timeline_held, 5, 1)
            val node = panel.control { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(held) == true }
            assertTrue(node.boundsInRoot.height > 10f)
            panel.activate(held)
            assertEquals(Seek(4, 73), edits.last())
            val poses = mapOf(0 to listOf(LayerPose(4, px = 60f, py = 40f)))
            state.animation.timeline = timeline.copy(motion = poses, tracks = emptyList())
            panel.settleDialog()
            panel.text(label(Res.string.anim_xsheet_empty_tracks))
            state.animation.viewMode = TimelineViewMode.FLIPBOOK
            panel.settleDialog()
            panel.text(label(Res.string.anim_xsheet_empty_tracks))
        }
    }

    @Test fun thumbnailsObserveVisibleKeysOnlyAndRefreshOnRevision() {
        val requests = mutableListOf<ThumbnailKey>()
        val image = ImageBitmap(32, 24)
        state.animation.viewMode = TimelineViewMode.FLIPBOOK
        state.animation.onThumbnail = { id, time, deliver ->
            requests += ThumbnailKey(id, time)
            deliver(if (time == 2) TimelineThumbnail(null, true) else TimelineThumbnail(image, false))
        }
        editor().use { panel ->
            panel.settleDialog()
            val expected = setOf(ThumbnailKey(51, 2), ThumbnailKey(51, 6))
            assertEquals(expected, requests.toSet())
            val blank = label(Res.string.timeline_blank_key)
            panel.control { it.getOrNull(SemanticsProperties.StateDescription) == blank }
            requests.clear()
            state.animation.thumbnailRevision++
            panel.settleDialog()
            assertEquals(expected, requests.toSet())
            panel.activate(label(Res.string.anim_settings_thumbnails))
            assertFalse(state.animation.showThumbnails)
            requests.clear()
            state.animation.thumbnailRevision++
            panel.settleDialog()
            assertTrue(requests.isEmpty())
            assertNull(panel.findControl { it.getOrNull(SemanticsProperties.StateDescription) == blank })
            panel.activate(label(Res.string.timeline_card, "Ink", 7, 3))
            assertEquals(Seek(6), edits.single())
        }
    }
}
