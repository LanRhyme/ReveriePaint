// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key as InputKey
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.*
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.TimelineAction.*
import com.reverie.paint.studio.TimelineEdit.Batch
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

    private fun editor(width: Int = 920, height: Int = 540, tiles: TileRenderer? = null) = Panel(width, height) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioTimeline(state, commands::add, layers::add, tiles) { fail("Changed layer animation display") }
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

    @Test fun aShortDockSeparatesPinnedTracksManualKeysAndTheOnionSwitch() {
        state.animation.timeline = timeline
        state.animation.onOnionChange = { _, _ -> fail("Commands must go through the controller") }
        val changes = mutableListOf<Boolean>()
        state.animation.onManualKeyframes = { changes += it }
        editor(360, 190).use { panel ->
            panel.settleDialog()
            val manual = label(Res.string.timeline_manual)
            val switch = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(manual) == true
            }
            val action = generateSequence(switch) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(action.boundsInRoot.height > 10f)
            assertTrue(action.config[SemanticsActions.OnClick].action?.invoke() == true)
            assertEquals(listOf(true), changes)
            assertFalse(state.animation.manualKeyframes)
            state.animation.manualKeyframes = true
            panel.settleDialog()
            panel.activate(Res.string.onion_toggle)
            panel.activate(Res.string.onion_settings)
            assertEquals(listOf(Command.OnionSkin, Command.OnionSettings), commands)
        }
        editor().use { panel ->
            panel.text(label(Res.string.timeline_exposure, 3))
            panel.activate(label(Res.string.timeline_pin, "Light"))
            assertEquals(Key(73, Onion, 5, 1), edits.single())
            state.animation.timeline = timeline.copy(
                tracks = listOf(timeline.tracks[0], timeline.tracks[1].copy(onion = true)),
            )
            panel.settleDialog()
            panel.activate(label(Res.string.timeline_unpin, "Light"))
            assertEquals(Key(73, Onion, 5, 0), edits.last())
            assertTrue(layers.isEmpty())
            assertEquals(0, state.document.active)
        }
    }

    @Test fun timelineOnionDialogStagesDistinctKeysSeparatelyFromTheLayerFlipbook() {
        val initial = OnionSettings(previous = 3, next = 2, opacity = 179, tint = 20)
        state.animation.timeline = timeline
        state.animation.onionSettings = initial
        val display = FrameDisplay(pin = true, onion = OnionSettings(next = 7))
        state.flipbook.display = display
        val changes = mutableListOf<Pair<Boolean, OnionSettings>>()
        state.animation.onOnionChange = { enabled, settings -> changes += enabled to settings }
        var dismissed = false
        fun dialog(height: Int) = Panel(760, height) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                OnionSettingsDialog(state, { dismissed = true }, state.animation::applyOnion)
            }
        }
        dialog(420).use { panel ->
            panel.settleDialog()
            for (button in listOf(Res.string.onion_reset, Res.string.cancel, Res.string.onion_apply)) {
                val bounds = panel.text(label(button)).boundsInRoot
                assertTrue(bounds.height > 10f && bounds.top > 0 && bounds.bottom < 420, bounds.toString())
            }
            panel.activate(Res.string.timeline_onion_keys)
            panel.activate(Res.string.cancel)
            assertTrue(dismissed)
            assertTrue(changes.isEmpty())
        }
        dialog(830).use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.timeline_onion_time_hint))
            panel.activate(Res.string.timeline_onion_keys)
            panel.text(label(Res.string.timeline_onion_keys_hint))
            panel.activate(Res.string.onion_smooth)
            panel.activate(Res.string.onion_apply)
            assertEquals(true to initial.copy(keyframesOnly = true, decay = OnionDecayMode.SMOOTH), changes.single())
        }
        assertEquals(initial, state.animation.onionSettings)
        assertEquals(display, state.flipbook.display)
    }

    @Test fun customOnionShortcutsDoNotAutoRepeatOrMutateTheDocument() {
        state.animation.timeline = timeline
        state.animation.onOnionChange = { _, _ -> }
        state.shortcuts = StudioShortcuts.decode("anim_onion\tF6\nonion_settings\tF7")
        val keyboard = state.keyboard
        val toggle = assertIs<Command>(state.shortcuts.owner("F6"))
        assertEquals(Command.OnionSkin, toggle)
        assertEquals(Command.OnionSettings, state.shortcuts.owner("F7"))
        assertTrue(state.available(toggle))
        assertTrue(keyboard.accept(InputKey.F6, toggle, 1))
        assertFalse(keyboard.accept(InputKey.F6, toggle, 600))
        keyboard.release(InputKey.F6)
        assertTrue(keyboard.accept(InputKey.F6, toggle, 800))
        keyboard.release(InputKey.F6)
        state.busy = true
        assertFalse(state.available(toggle))
        assertFalse(state.available(Command.OnionSettings))
        assertTrue(edits.isEmpty())
    }

    @Test fun heldCellsToggleTheirOwnerAndDeletingEverythingRequiresConfirmation() {
        state.animation.timeline = timeline
        editor().use { panel ->
            panel.activate(Res.string.timeline_multi)
            panel.text(label(Res.string.timeline_selected, 1))
            panel.activate("Ink · " + label(Res.string.timeline_held, 6, 3))
            panel.text(label(Res.string.timeline_selected, 0))
            panel.activate("Ink · " + label(Res.string.timeline_key, 9))
            panel.activate(Res.string.timeline_invert)
            panel.activate(Res.string.timeline_batch_duplicate)
            assertEquals(Batch(51, TimelineBatch.Duplicate, listOf(2)), edits.single())
            panel.activate(Res.string.timeline_select_all)
            panel.activate(Res.string.timeline_batch_delete)
            panel.text(label(Res.string.timeline_delete_all))
            panel.activate(Res.string.cancel)
            assertEquals(1, edits.size)
            panel.activate(Res.string.timeline_batch_delete)
            panel.activate(Res.string.common_delete)
            val request = Batch(51, TimelineBatch.Delete, listOf(2, 8))
            assertEquals(request, edits.last())
            panel.text(label(Res.string.timeline_selected, 2))
            state.animation.batchApplied(request)
            panel.settleDialog()
            panel.activate(Res.string.timeline_multi)
            panel.activate(Res.string.timeline_batch_exit)
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun timingDialogSendsSignedOffsetsAndFrameIntervals() {
        state.animation.timeline = timeline
        editor().use { panel ->
            panel.activate(Res.string.timeline_multi)
            panel.activate(Res.string.timeline_select_all)
            val times = listOf(2, 8)
            panel.activate(Res.string.timeline_timing)
            panel.activate(Res.string.timeline_move_left)
            panel.activate(Res.string.common_apply)
            assertEquals(Batch(51, TimelineBatch.Shift, times, -1), edits.last())
            panel.activate(Res.string.timeline_timing)
            panel.activate(Res.string.timeline_adjust)
            panel.type("2")
            panel.activate(Res.string.common_apply)
            assertEquals(Batch(51, TimelineBatch.AdjustExposure, times, 2), edits.last())
            panel.activate(Res.string.timeline_timing)
            panel.activate(Res.string.timeline_interval)
            panel.type("3")
            panel.activate(Res.string.common_apply)
            assertEquals(Batch(51, TimelineBatch.SetDuration, times, 3), edits.last())
            assertSame(timeline, state.animation.timeline)
        }
    }

    @Test fun clipboardSupportsOtherTracksAndNeverOverwritesWithoutConfirmation() {
        state.animation.timeline = timeline
        editor().use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_copy)
            assertEquals(Batch(51, TimelineBatch.Copy, listOf(2)), edits.single())
            state.animation.hasClipboard = true
            state.document = state.document.copy(active = 1)
            panel.settleDialog()
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_paste)
            assertEquals(Batch(73, TimelineBatch.Paste, listOf(5)), edits.last())
            state.animation.timeline = timeline.copy(current = 4)
            panel.settleDialog()
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_paste)
            panel.text(label(Res.string.timeline_overwrite))
            assertEquals(2, edits.size)
            panel.activate(Res.string.timeline_paste)
            assertEquals(Batch(73, TimelineBatch.Paste, listOf(4)), edits.last())
        }
    }

    @Test fun clearUsesTheCellButRippleAndCutUseItsOwningKeyframe() {
        state.animation.timeline = timeline
        editor().use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_clear)
            panel.text(label(Res.string.timeline_clear_confirm))
            panel.activate(Res.string.timeline_clear)
            assertEquals(Batch(51, TimelineBatch.Clear, listOf(5)), edits.single())
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_cut)
            panel.text(label(Res.string.timeline_cut_confirm))
            panel.activate(Res.string.timeline_cut)
            assertEquals(Batch(51, TimelineBatch.Cut, listOf(2)), edits.last())
            panel.activate(Res.string.timeline_frame_menu)
            panel.type("3")
            panel.activate(Res.string.common_apply)
            assertEquals(Batch(51, TimelineBatch.RippleDuration, listOf(2), 3), edits.last())
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_ripple_delete)
            panel.activate(Res.string.common_delete)
            assertEquals(Batch(51, TimelineBatch.RippleDelete, listOf(2)), edits.last())
        }
    }

    @Test fun copyPromptAndProjectPreviewStayDistinctInShortWindows() {
        val frame = ImageBitmap(4, 3)
        val preview = TimelinePreview(timeline, List(8) { frame })
        var copied = false
        var exported: Pair<AnimationPlaybackMode, Int>? = null
        state.animation.onOnionChange = { _, _ -> fail("Preview changed the reference display") }
        state.animation.onManualKeyframes = { fail("Preview changed drawing preferences") }
        for (project in listOf(false, true)) {
            state.animation.timeline = timeline.takeIf { project }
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
                for (id in listOf(Res.string.timeline_manual, Res.string.onion_toggle)) {
                    val name = label(id)
                    assertNull(panel.findControl {
                        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true
                    })
                }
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

    @Test fun cyclesUseSelectedKeyBoundsAndLeaveTheSelectionAndPlayheadAlone() {
        state.animation.timeline = timeline
        editor(920, 740).use { panel ->
            panel.activate(Res.string.timeline_multi)
            panel.activate(Res.string.timeline_select_all)
            panel.activate(Res.string.timeline_cycles)
            panel.activate(Res.string.timeline_cycle_more)
            panel.text(label(Res.string.timeline_cycle_length, 22, "0.183"))
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.Cycles(listOf(AnimationCycle(2, 8, 3))), edits.single())
            panel.text(label(Res.string.timeline_selected, 2))
            assertSame(timeline, state.animation.timeline)
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun cyclesKeepOtherRangesWhenChangingOrRemovingOneSegment() {
        val cycle = AnimationCycle(4, 6, 3)
        val other = AnimationCycle(12, 19, 2)
        state.animation.timeline = timeline.copy(cycles = listOf(cycle, other))
        editor(920, 740).use { panel ->
            val item = label(Res.string.timeline_cycle_item, 5, 7, 3)
            panel.control { it.getOrNull(SemanticsProperties.StateDescription) == item }
            panel.activate(Res.string.timeline_cycles)
            panel.text(label(Res.string.timeline_cycle_overlap))
            panel.activate(item)
            panel.activate(Res.string.timeline_cycle_less)
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.Cycles(listOf(cycle.copy(plays = 2), other)), edits.single())
            val remove = label(Res.string.timeline_cycle_delete, 5, 7)
            panel.activate(Res.string.timeline_cycles)
            panel.activate(remove)
            panel.activate(Res.string.cancel)
            assertEquals(1, edits.size)
            panel.activate(remove)
            panel.activate(Res.string.common_delete)
            assertEquals(TimelineEdit.Cycles(listOf(other)), edits.last())
        }
    }

    @Test fun shortCycleDialogKeepsApplyVisibleAndUsesOneBasedInput() {
        state.animation.timeline = timeline
        editor(720, 480).use { panel ->
            panel.activate(Res.string.timeline_cycles)
            val bounds = panel.text(label(Res.string.common_apply)).boundsInRoot
            assertTrue(bounds.height > 10f && bounds.top > 0 && bounds.bottom < 480, bounds.toString())
            panel.type("7")
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.Cycles(listOf(AnimationCycle(6, 9, 2))), edits.single())
        }
    }

    @Test fun heldDrawingOffersCustomInbetweenFramesWithTheForegroundColor() {
        state.animation.timeline = timeline
        state.color = Color(0xff713247)
        editor(760, 480).use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_inbetween)
            panel.text(label(Res.string.timeline_inbetween_pair, 3, 9))
            panel.text("50%")
            panel.type("9")
            panel.text(label(Res.string.timeline_inbetween_inside))
            assertTrue(edits.isEmpty())
            panel.type("4")
            val slider = panel.control {
                it.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == 1f..99f
            }
            assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(25f) == true)
            panel.settleDialog()
            panel.text("25%")
            val bounds = panel.text(label(Res.string.common_apply)).boundsInRoot
            assertTrue(bounds.height > 10f && bounds.top > 0 && bounds.bottom < 480, bounds.toString())
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.Inbetween(51, 2, 8, 3, .25f, 0xff713247.toInt()), edits.single())
            assertSame(timeline, state.animation.timeline)
        }
    }

    @Test fun adjacentKeysAskBeforeShiftingAndPropagateInEitherDirection() {
        val track = RasterTrack(0, listOf(RasterKeyframe(2), RasterKeyframe(5), RasterKeyframe(6)))
        state.animation.timeline = timeline.copy(tracks = listOf(track))
        editor().use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_inbetween)
            panel.text(label(Res.string.timeline_inbetween_push, 7))
            panel.activate(Res.string.cancel)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_propagate)
            panel.text(label(Res.string.timeline_propagate_pair, 3, 6))
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.PropagateColor(51, 2, 5), edits.single())
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_propagate)
            panel.activate(Res.string.timeline_color_next)
            panel.text(label(Res.string.timeline_propagate_pair, 7, 6))
            panel.activate(Res.string.common_apply)
            assertEquals(TimelineEdit.PropagateColor(51, 6, 5), edits.last())
        }
    }

    @Test fun conversionFromTheClipboardMenuOrMultiSelectUsesLocalizedUniqueNames() {
        state.animation.timeline = timeline
        val occupied = label(Res.string.timeline_to_layers_group, 1)
        val other = state.document.layers[1].copy(name = occupied)
        state.document = state.document.copy(layers = listOf(state.document.layers[0], other))
        val unique = label(Res.string.timeline_to_layers_group, 2)
        editor().use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_to_layers)
            panel.text(unique)
            panel.activate(Res.string.common_apply)
            val request = assertIs<TimelineEdit.FramesToLayers>(edits.single())
            assertEquals(51L, request.layerId)
            assertEquals(listOf(2, 8), request.times)
            assertEquals(unique, request.groupName)
            assertEquals(label(Res.string.timeline_to_layers_name, "02"), request.frameName("02"))
            panel.activate(Res.string.timeline_multi)
            panel.activate(Res.string.timeline_to_layers)
            panel.text(label(Res.string.timeline_to_layers_name, "02"))
            panel.activate(Res.string.common_apply)
            assertEquals(request.copy(times = listOf(2)), edits.last())
            panel.text(label(Res.string.timeline_selected, 1))
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun anOversizedTrackCanStillConvertAnExplicitSubset() {
        val track = RasterTrack(0, List(65) { RasterKeyframe(it) })
        state.animation.timeline = timeline.copy(tracks = listOf(track))
        editor().use { panel ->
            panel.activate(Res.string.timeline_frame_menu)
            panel.activate(Res.string.timeline_to_layers)
            panel.text(label(Res.string.timeline_to_layers_limit, 64))
            panel.activate(Res.string.cancel)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.timeline_multi)
            panel.activate(Res.string.timeline_to_layers)
            panel.activate(Res.string.common_apply)
            assertEquals(listOf(5), assertIs<TimelineEdit.FramesToLayers>(edits.single()).times)
        }
    }

    @Test fun cameraEditorStagesAnInsertionThenCommitsExistingKeysOnReleaseAndSeeksFromTheList() {
        val start = CameraKey(2)
        val end = CameraKey(8, tx = 120f)
        val original = timeline.copy(camera = listOf(start, end))
        val document = state.document
        state.animation.timeline = original
        state.animation.onEdit = { edit ->
            edits += edit
            val current = assertNotNull(state.animation.timeline)
            state.animation.timeline = when (edit) {
                is TimelineEdit.Camera -> current.copy(camera = edit.keys)
                is TimelineEdit.Seek -> current.copy(current = edit.time)
                else -> fail("Unexpected camera edit $edit")
            }
        }
        var tileDraws = 0
        editor(920, 880) {
            tileDraws++
            drawRect(Color.White)
        }.use { panel ->
            panel.activate(Res.string.timeline_camera)
            assertTrue(tileDraws > 0)
            val toggle = label(Res.string.timeline_camera_enable)
            val switch = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(toggle) == true
            }
            val button = generateSequence(switch) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true)
            panel.settleDialog()
            assertFalse(state.animation.cameraEnabled)
            assertSame(original, state.animation.timeline)
            assertTrue(edits.isEmpty())
            state.animation.cameraEnabled = true
            panel.settleDialog()
            fun adjust(range: ClosedFloatingPointRange<Float>, value: Float) {
                val slider = panel.control { it.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range == range }
                assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(value) == true)
                panel.settleDialog()
            }
            adjust(.2f..4f, 2f)
            assertTrue(edits.isEmpty())
            panel.activate(Res.string.timeline_camera_set)
            val inserted = CameraKey(5, tx = 60f, scale = 2f)
            assertEquals(TimelineEdit.Camera(listOf(start, inserted, end)), edits.single())
            adjust(-180f..180f, -90f)
            val updated = inserted.copy(rotDeg = -90f)
            assertEquals(TimelineEdit.Camera(listOf(start, updated, end)), edits.last())
            assertEquals(2, edits.size)
            panel.activate(label(Res.string.timeline_camera_entry, 9, "120", "0", "1", "0"))
            assertEquals(TimelineEdit.Seek(8), edits.last())
            panel.type("3")
            panel.activate(Res.string.timeline_jump)
            assertEquals(TimelineEdit.Seek(2), edits.last())
            panel.activate(label(Res.string.timeline_camera_remove, 6))
            panel.activate(Res.string.cancel)
            assertEquals(4, edits.size)
            panel.activate(label(Res.string.timeline_camera_remove, 6))
            panel.activate(Res.string.common_delete)
            assertEquals(TimelineEdit.Camera(original.camera), edits.last())
            panel.activate(Res.string.timeline_camera_clear)
            panel.activate(Res.string.common_delete)
            assertEquals(TimelineEdit.Camera(emptyList()), edits.last())
            assertSame(document, state.document)
            assertTrue(layers.isEmpty())
        }
    }

    @Test fun cameraMarksCoexistWithCyclesAndKeepTheirMeaningWhenTheCameraIsOff() {
        state.animation.timeline = timeline.copy(
            camera = listOf(CameraKey(5)), cycles = listOf(AnimationCycle(4, 7, 2)),
        )
        state.animation.cameraEnabled = false
        editor(760, 380).use { panel ->
            val marker = label(Res.string.timeline_camera_key, 6)
            val cycle = label(Res.string.timeline_cycle_item, 5, 8, 2)
            panel.control { it.getOrNull(SemanticsProperties.StateDescription) == "$marker · $cycle" }
            panel.activate(Res.string.timeline_camera)
            for (name in listOf(Res.string.common_close, Res.string.timeline_camera_clear)) {
                val bounds = panel.text(label(name)).boundsInRoot
                assertTrue(bounds.height > 10f && bounds.top >= 0f && bounds.bottom <= 380f, bounds.toString())
            }
            panel.activate(Res.string.common_close)
            assertTrue(edits.isEmpty())
            assertFalse(state.animation.cameraEnabled)
        }
    }

    @Test fun markerShortcutsTargetTheCurrentLayerAndKeepTheBandSeekableWithoutFrameActions() {
        state.document = state.document.copy(active = 1)
        state.animation.timeline = timeline
        state.animation.onOnionChange = { _, _ -> fail("A static layer must not receive an onion change") }
        editor().use { panel ->
            panel.activate(Res.string.timeline_static_set_bg)
            assertEquals(TimelineEdit.StaticLayer(73, foreground = false, enabled = true), edits.single())
            assertSame(timeline, state.animation.timeline)
            state.animation.timeline = timeline.copy(backgroundLayer = 1)
            panel.settleDialog()
            panel.text(label(Res.string.timeline_static_shared))
            for (value in listOf(
                label(Res.string.timeline_blank), label(Res.string.timeline_multi),
                label(Res.string.timeline_pin, "Light"), label(Res.string.timeline_unpin, "Light"),
            )) {
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
                })
            }
            val badge = label(Res.string.timeline_static_bg)
            panel.activate("Light · $badge · " + label(Res.string.timeline_time, 8))
            assertEquals(TimelineEdit.Seek(7), edits.last())
            panel.activate(Res.string.timeline_static_set_fg)
            assertEquals(TimelineEdit.StaticLayer(73, foreground = true, enabled = true), edits.last())
            state.animation.timeline = timeline.copy(foregroundLayer = 1)
            val layers = state.document.layers
            state.document = state.document.copy(layers = listOf(layers[0], layers[1].copy(locked = true)))
            panel.settleDialog()
            panel.activate(Res.string.timeline_static_clear_fg)
            assertEquals(TimelineEdit.StaticLayer(73, foreground = true, enabled = false), edits.last())
            assertTrue(this.layers.isEmpty())
        }
    }

    @Test fun trackMenuAssignsAnUnselectedLayerAndExplainsWhyAMultiKeyTrackIsProtected() {
        state.animation.timeline = timeline
        editor().use { panel ->
            val header = generateSequence(panel.text("Light")) { it.parent }.first {
                SemanticsActions.OnLongClick in it.config
            }
            assertTrue(header.config[SemanticsActions.OnLongClick].action?.invoke() == true)
            panel.settleDialog()
            val title = panel.text(label(Res.string.timeline_static_set_fg))
            val action = generateSequence(title) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertTrue(action.config[SemanticsActions.OnClick].action?.invoke() == true)
            panel.settleDialog()
            assertEquals(TimelineEdit.StaticLayer(73, foreground = true, enabled = true), edits.single())
            assertEquals(0, state.document.active)
            assertTrue(layers.isEmpty())
            panel.activate("Ink")
            panel.text(label(Res.string.timeline_static_multi))
            assertEquals(1, edits.size)
        }
    }

    @Test fun aHiddenFillLayerCanBecomeAStaticBackgroundEvenInAShortDock() {
        val sky = StudioLayer(96, "Sky", false, false, 255, node = LayerNode(LayerKind.Fill))
        state.document = state.document.copy(layers = state.document.layers + sky, active = 2)
        state.animation.timeline = timeline
        editor(360, 190).use { panel ->
            panel.settleDialog()
            panel.text("Sky")
            val chip = panel.text(label(Res.string.timeline_static_bg))
            val bounds = chip.boundsInRoot
            assertTrue(bounds.height > 8f && bounds.top >= 0f && bounds.bottom <= 190f, bounds.toString())
            panel.activate(Res.string.timeline_static_set_bg)
            assertEquals(TimelineEdit.StaticLayer(96, foreground = false, enabled = true), edits.single())
            assertFalse(state.document.layers.last().visible)
        }
    }

    @Test fun importingAnAnimationAtHighFpsRequiresConsentForOverlappingKeys() {
        val calls = mutableListOf<Triple<Long, Int, Int>>()
        state.animation.onImportMedia = { id, time, fps -> calls += Triple(id, time, fps) }
        state.animation.timeline = timeline
        editor(850, 680).use { panel ->
            panel.activate(Res.string.timeline_media_title)
            panel.text(label(Res.string.timeline_time, 6) + " · Ink")
            panel.text(label(Res.string.timeline_media_animated, 120))
            panel.text(label(Res.string.timeline_media_video, 60))
            panel.text(label(Res.string.timeline_media_fast))
            val warning = label(Res.string.timeline_media_overwrite, 9)
            panel.text(warning)
            val choose = panel.text(label(Res.string.timeline_media_choose))
            assertTrue(generateSequence(choose) { it.parent }.any { SemanticsProperties.Disabled in it.config })
            panel.activate(Res.string.cancel)
            assertTrue(calls.isEmpty())
            panel.activate(Res.string.timeline_media_title)
            panel.activate(warning)
            panel.activate(Res.string.timeline_media_choose)
            assertEquals(Triple(51L, 5, 120), calls.single())
            assertSame(timeline, state.animation.timeline)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun theOriginalDrawingAndFileActionsStayInViewInAShortImportDialog() {
        val calls = mutableListOf<Triple<Long, Int, Int>>()
        state.animation.onImportMedia = { id, time, fps -> calls += Triple(id, time, fps) }
        editor(620, 350).use { panel ->
            panel.activate(Res.string.timeline_media_title)
            for (id in listOf(
                Res.string.timeline_media_replace_original, Res.string.timeline_media_choose, Res.string.cancel,
            )) {
                val bounds = panel.text(label(id)).boundsInRoot
                assertTrue(bounds.height > 8f && bounds.top >= 0f && bounds.bottom <= 350f, bounds.toString())
            }
            panel.activate(Res.string.timeline_media_replace_original)
            panel.activate(Res.string.timeline_media_choose)
            assertEquals(Triple(51L, 0, 12), calls.single())
            assertNull(state.animation.timeline)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun theFileMenuCanImportToAStaticLayerWithNoTimelinePanel() {
        val calls = mutableListOf<Triple<Long, Int, Int>>()
        state.animation.onImportMedia = { id, time, fps -> calls += Triple(id, time, fps) }
        state.animation.timeline = timeline.copy(tracks = listOf(timeline.tracks.last()))
        Panel(900, 720) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                WorkspaceMenu(state, commands::add, "Canvas", ColorPainter(Color.Blue))
            }
        }.use { panel ->
            assertNotNull(state.openWorkspaceMenu).invoke()
            panel.settleDialog()
            panel.activate(Res.string.file_menu)
            panel.activate(Res.string.timeline_media_title)
            panel.text(label(Res.string.timeline_media_keep))
            assertTrue(state.workspaceMenuOpen)
            panel.activate(Res.string.timeline_media_choose)
            assertFalse(state.workspaceMenuOpen)
            assertEquals(Triple(51L, 5, 120), calls.single())
            assertTrue(commands.isEmpty())
            assertTrue(edits.isEmpty())
        }
    }
}
