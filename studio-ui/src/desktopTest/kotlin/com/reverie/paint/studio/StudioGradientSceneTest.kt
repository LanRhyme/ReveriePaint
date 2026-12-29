// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioGradientSceneTest {
    private class Editor(width: Int = 930, height: Int = 1120, mapOnly: Boolean = false) : AutoCloseable {
        val state = StudioState()
        var open by mutableStateOf(true)
        var imported = false
        var exported = emptyList<GradientColorStop>()
        var shape = ""
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            shape = state.gradient.title()
            if (mapOnly) {
                StudioGradientMapEditor(state, state.gradient.stops, state.gradient.reverse) { stops, reverse ->
                    assertTrue(EditableGradient.validStops(stops))
                    state.gradient = StudioGradient(stops = stops, reverse = reverse)
                }
            } else if (open) {
                StudioGradientDialog(state, { open = false }, { imported = true }, { exported = it })
            }
        }

        init { render(32) }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
            )
        }

        fun label(id: StringResource) = runBlocking { getString(id) }

        fun control(id: StringResource): SemanticsNode {
            val name = label(id)
            return find { config ->
                config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true ||
                    (SemanticsActions.OnClick in config &&
                        config.getOrNull(SemanticsProperties.Text)?.any { it.text == name } == true)
            }
        }

        fun click(node: SemanticsNode) {
            val button = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
            assertFalse(SemanticsProperties.Disabled in button.config)
            assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = click(control(id))

        fun adjust(id: StringResource, value: Float) {
            assertTrue(control(id).config[SemanticsActions.SetProgress].action?.invoke(value) == true)
            render()
        }

        fun insertAt(fraction: Float) {
            val bounds = control(Res.string.gradients_preview).boundsInRoot
            gesture(Offset(bounds.left + bounds.width * fraction, bounds.top + 12f))
        }

        fun centerMarker(drag: Float = 0f) {
            val bounds = control(Res.string.gradients_preview).boundsInRoot
            gesture(Offset(bounds.center.x, bounds.bottom - 21f), drag)
        }

        private fun gesture(start: Offset, drag: Float = 0f) {
            fun send(type: PointerEventType, position: Offset) {
                scene.sendPointerEvent(
                    type, position = position, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
                render()
            }
            val end = start + Offset(drag, 0f)
            send(PointerEventType.Press, start)
            if (drag != 0f) send(PointerEventType.Move, end)
            send(PointerEventType.Release, end)
        }

        override fun close() = scene.close()
    }

    @Test fun mapUsesClassicPalettesAndAllowsInsertingMovingAndDeletingReversedStops() {
        Editor(348, 880, mapOnly = true).use { ui ->
            assertTrue(ui.state.gradient.stops.isEmpty())
            assertEquals(8, gradientMapPresets.size)
            gradientMapPresets.forEach { preset ->
                ui.click(preset.name)
                assertEquals(preset.stops, ui.state.gradient.stops)
            }
            val film = ui.state.gradient.stops
            ui.click(Res.string.gradient_reverse_action)
            assertTrue(ui.state.gradient.reverse)
            ui.insertAt(.75f)
            assertEquals(4, ui.state.gradient.stops.size)
            assertEquals(.25f, ui.state.gradient.stops[1].position, .004f)
            ui.adjust(Res.string.gradients_position, .9f)
            assertTrue(ui.state.gradient.stops[1].position < film[1].position)
            ui.click(Res.string.gradient_delete_stop)
            assertEquals(film, ui.state.gradient.stops)
            ui.click(Res.string.gradient_delete_stop)
            assertEquals(2, ui.state.gradient.stops.size)
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.gradient_delete_stop).config)
        }
    }

    @Test fun mapStopColorRequiresValidHexAndOnlyCommitsAfterConfirmation() {
        Editor(mapOnly = true).use { ui ->
            val stops = listOf(GradientColorStop(.1f, 0x80202020.toInt()), GradientColorStop(.8f, -1))
            ui.state.gradient = StudioGradient(stops = stops)
            ui.render()
            ui.click(Res.string.gradient_map_add_stop)
            val initial = ui.state.gradient
            assertEquals(.45f, initial.stops[1].position, .001f)
            assertEquals(0xc0909090.toInt(), initial.stops[1].colorArgb)
            val foreground = ui.state.color
            val tab = ui.state.colorTab
            ui.click(Res.string.gradient_set_stop_color)
            assertTrue(ui.state.editingText)
            ui.click(ui.find {
                SemanticsActions.OnClick in it &&
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "#909090" } == true
            })
            val input = ui.find { SemanticsActions.SetText in it }
            fun type(value: String) {
                assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
                ui.render()
            }
            type("-01234")
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.confirm).config)
            type("#7A0102")
            ui.click(Res.string.confirm)
            assertTrue(ui.state.editingText)
            ui.adjust(Res.string.opacity, .5f)
            assertEquals(initial, ui.state.gradient)
            ui.click(Res.string.common_confirm)
            assertFalse(ui.state.editingText)
            assertEquals(0x807A0102.toInt(), ui.state.gradient.stops[1].colorArgb)
            assertEquals(stops.first(), ui.state.gradient.stops.first())
            assertEquals(stops.last(), ui.state.gradient.stops.last())
            ui.click(Res.string.gradient_set_stop_color)
            ui.adjust(Res.string.opacity, .9f)
            for (page in StudioColorTab.entries) {
                ui.click(page.title)
                ui.render(16)
                assertEquals(tab, ui.state.colorTab)
            }
            ui.click(Res.string.common_cancel)
            assertFalse(ui.state.editingText)
            assertEquals(foreground, ui.state.color)
            assertEquals(0x807A0102.toInt(), ui.state.gradient.stops[1].colorArgb)
        }
    }

    @Test fun nestedColorPickerKeepsParentShortcutsBlockedAndPreservesStopOpacity() {
        Editor(720, 660, mapOnly = true).use { ui ->
            val stops = listOf(GradientColorStop(0f, 0x40abcdef), GradientColorStop(1f, -1))
            ui.state.gradient = StudioGradient(stops = stops)
            ui.state.editingText = true
            ui.state.colorTab = StudioColorTab.Palette
            ui.render()
            ui.click(Res.string.gradient_set_stop_color)
            ui.click(ui.find {
                SemanticsActions.OnClick in it &&
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "#ABCDEF" } == true
            })
            ui.click(Res.string.cancel)
            ui.click(Res.string.common_confirm)
            assertTrue(ui.state.editingText)
            assertEquals(stops, ui.state.gradient.stops)
            ui.state.editingText = false
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun mapKeepsTheLimitAndNeverPublishesAnInvalidRamp() {
        Editor(mapOnly = true).use { ui ->
            val full = List(EditableGradient.MAX_STOPS) { GradientColorStop(it / 63f, -1) }
            ui.state.gradient = StudioGradient(stops = full)
            ui.render()
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.gradient_map_add_stop).config)
            ui.insertAt(.2f)
            assertEquals(full, ui.state.gradient.stops)
            ui.state.gradient = StudioGradient(stops = listOf(GradientColorStop(Float.NaN, 0)))
            ui.render()
            ui.click(Res.string.gradient_reverse_action)
            assertEquals(gradientMapPresets.first().stops, ui.state.gradient.stops)
        }
    }

    @Test fun shapeAndRepeatAreIndependentAndAngularRampsDisableRepeat() {
        Editor().use { ui ->
            ui.click(Res.string.common_more)
            assertTrue(ui.state.editingText)
            ui.click(Res.string.gradients_none)
            ui.click(Res.string.gradients_mirror)
            ui.click(Res.string.gradients_linear)
            ui.click(Res.string.gradients_angle)
            assertEquals(2, ui.state.gradient.kind)
            assertTrue(SemanticsProperties.Disabled in ui.control(Res.string.gradients_none).config)
            ui.click(Res.string.gradients_angle)
            ui.click(Res.string.gradients_diamond)
            assertEquals(ui.label(Res.string.gradients_diamond), ui.shape)
            assertEquals(StudioGradient(4, 2), ui.state.gradient)
            ui.click(Res.string.gradients_done)
            assertFalse(ui.open)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun reversedTrackMapsPointersBackToTheOriginalPositionsWithoutCopyingDisplayEndpoints() {
        Editor().use { ui ->
            ui.click(Res.string.common_more)
            val start = GradientColorStop(.16f, 0x00AABBCC)
            val end = GradientColorStop(.8f, 0xFF33DDFF.toInt())
            ui.state.gradient = StudioGradient(stops = listOf(start, end))
            ui.render()
            ui.click(Res.string.gradients_reverse)
            ui.insertAt(.75f)
            val edited = ui.state.gradient
            assertTrue(edited.reverse)
            assertEquals(3, edited.stops.size)
            assertEquals(.25f, edited.stops[1].position, .003f)
            assertEquals(start, edited.stops.first())
            assertEquals(end, edited.stops.last())
            ui.click(Res.string.common_cancel)
            assertEquals(edited, ui.state.gradient)
            ui.click(Res.string.gradients_export)
            assertEquals(edited.stops, ui.exported)
            ui.click(Res.string.gradients_remove)
            assertEquals(listOf(start, end), ui.state.gradient.stops)
            ui.adjust(Res.string.gradients_position, 0f)
            assertEquals(0f, ui.state.gradient.stops.first().position)
        }
    }

    @Test fun fillMirrorsStopsIndependentlyOfDirectionAndKeepsTheSameColorSelected() {
        Editor().use { ui ->
            val start = GradientColorStop(.125f, 0x40123456)
            val middle = GradientColorStop(.25f, 0x00AABBCC)
            val end = GradientColorStop(.75f, -1)
            val initial = StudioGradient(4, 2, true, listOf(start, middle, end), opacity = .7f, dither = false)
            ui.state.gradient = initial
            ui.render()
            ui.click(Res.string.gradient_reverse_action)
            val flipped = listOf(end.copy(position = .25f), middle.copy(position = .75f), start.copy(position = .875f))
            assertEquals(initial.copy(stops = flipped), ui.state.gradient)
            ui.click(Res.string.gradient_distribute_stops)
            ui.click(Res.string.common_more)
            ui.adjust(Res.string.opacity, .5f)
            val result = listOf(
                end.copy(position = 0f), middle.copy(position = .5f), GradientColorStop(1f, 0x80123456.toInt()),
            )
            assertEquals(initial.copy(stops = result), ui.state.gradient)
            ui.click(Res.string.gradients_export)
            assertEquals(result, ui.exported)
        }
    }

    @Test fun fillSnapshotsTransparentInkOnEditAndRestoresTheCustomRampAfterSwitchingSource() {
        Editor().use { ui ->
            ui.click(Res.string.common_more)
            ui.state.color = Color(0xFF114488)
            ui.render()
            ui.click(Res.string.gradient_dynamic_fg_trans)
            ui.click(Res.string.gradient_reverse_action)
            val frozen = listOf(GradientColorStop(0f, 0x00114488), GradientColorStop(1f, 0xFF114488.toInt()))
            assertEquals(frozen, ui.state.gradient.stops)
            ui.click(Res.string.gradient_dynamic_fg_bg)
            ui.state.color = Color.Red
            ui.render()
            ui.click(Res.string.gradient_custom_presets)
            assertEquals(frozen, ui.state.gradient.stops)
        }
    }

    @Test fun fillPickerOpensForMarkerTapAndColorLabelButNotDrag() {
        Editor().use { ui ->
            val stops = listOf(GradientColorStop(0f, -1), GradientColorStop(.5f, 0x40123456), GradientColorStop(1f, 0))
            val foreground = ui.state.color
            ui.state.gradient = StudioGradient(stops = stops)
            ui.render()
            val track = ui.control(Res.string.gradients_preview).boundsInRoot
            ui.centerMarker()
            assertEquals(2, ui.state.inputDialogCount)
            ui.adjust(Res.string.opacity, .5f)
            assertEquals(stops, ui.state.gradient.stops)
            ui.click(Res.string.common_confirm)
            val edited = listOf(stops.first(), GradientColorStop(.5f, 0x80123456.toInt()), stops.last())
            assertEquals(edited, ui.state.gradient.stops)
            ui.click(Res.string.gradient_set_stop_color)
            ui.adjust(Res.string.opacity, .9f)
            ui.click(Res.string.common_cancel)
            assertEquals(edited, ui.state.gradient.stops)
            ui.render(24)
            assertEquals(track, ui.control(Res.string.gradients_preview).boundsInRoot)
            ui.centerMarker(drag = 96f)
            assertEquals(1, ui.state.inputDialogCount)
            assertTrue(ui.state.gradient.stops[1].position > .55f, ui.state.gradient.stops.toString())
            assertEquals(edited[1].colorArgb, ui.state.gradient.stops[1].colorArgb)
            assertEquals(foreground, ui.state.color)
            ui.click(Res.string.gradients_done)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun hexadecimalEditsPreserveStopAlphaAndNeverChangeTheMainColor() {
        Editor().use { ui ->
            ui.click(Res.string.common_more)
            val foreground = ui.state.color
            ui.click(Res.string.gradient_dynamic_fg_trans)
            ui.click(Res.string.gradients_add)
            ui.adjust(Res.string.gradients_position, .7f)
            ui.adjust(Res.string.opacity, .5f)
            ui.click(ui.find {
                SemanticsActions.OnClick in it &&
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == foreground.paletteHex() } == true
            })
            val input = ui.find { SemanticsActions.SetText in it }
            assertTrue(ui.state.editingText)
            assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("7B4569")) == true)
            ui.render()
            ui.click(Res.string.confirm)
            assertTrue(ui.state.editingText)
            val stops = ui.state.gradient.stops
            assertEquals(GradientColorStop(.7f, 0x807B4569.toInt()), stops[1])
            assertEquals(0, stops.last().colorArgb ushr 24)
            assertEquals(foreground, ui.state.color)
            ui.click(Res.string.gradient_dynamic_fg_bg)
            assertTrue(ui.state.gradient.stops.isEmpty())
            ui.click(Res.string.gradient_custom_presets)
            assertEquals(stops, ui.state.gradient.stops)
            ui.state.previousColor = Color.Green
            ui.state.secondaryColor = Color.Blue
            ui.click(Res.string.gradients_background)
            assertEquals(Color.Blue.copy(alpha = .5f), Color(ui.state.gradient.stops[1].colorArgb))
            assertEquals(Color.Green, ui.state.previousColor)
        }
    }

    @Test fun shortWindowKeepsDoneVisibleAndScrollsToTheImportAndExportActions() {
        Editor(480, 405).use { ui ->
            ui.click(Res.string.common_more)
            val done = ui.control(Res.string.gradients_done).boundsInRoot
            val column = ui.find { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            ui.render(60)
            assertEquals(done, ui.control(Res.string.gradients_done).boundsInRoot)
            assertTrue(ui.control(Res.string.gradients_export).boundsInRoot.height > 0f)
            ui.click(Res.string.gradients_export)
            assertEquals(ui.state.gradient.effectiveStops(ui.state), ui.exported)
            assertTrue(ui.control(Res.string.gradients_import).boundsInRoot.height > 0f)
            ui.click(Res.string.gradients_import)
            assertTrue(ui.imported)
        }
    }
}
