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
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioGradientSceneTest {
    private class Editor(width: Int = 930, height: Int = 1120) : AutoCloseable {
        val state = StudioState()
        var open by mutableStateOf(true)
        var imported = false
        var exported = emptyList<GradientColorStop>()
        var shape = ""
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            shape = state.gradient.title()
            if (open) StudioGradientDialog(state, { open = false }, { imported = true }, { exported = it })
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
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = click(control(id))

        fun adjust(id: StringResource, value: Float) {
            assertTrue(control(id).config[SemanticsActions.SetProgress].action?.invoke(value) == true)
            render()
        }

        fun insertAt(fraction: Float) {
            val bounds = control(Res.string.gradients_preview).boundsInRoot
            val point = Offset(bounds.left + bounds.width * fraction, bounds.top + 12f)
            for (down in listOf(true, false)) {
                scene.sendPointerEvent(
                    if (down) PointerEventType.Press else PointerEventType.Release,
                    position = point, type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = down), button = PointerButton.Primary,
                )
                render()
            }
        }

        override fun close() = scene.close()
    }

    @Test fun shapeAndRepeatAreIndependentAndAngularRampsDisableRepeat() {
        Editor().use { ui ->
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
            ui.click(Res.string.gradients_export)
            assertEquals(edited.stops, ui.exported)
            ui.click(Res.string.gradients_remove)
            assertEquals(listOf(start, end), ui.state.gradient.stops)
            ui.adjust(Res.string.gradients_position, 0f)
            assertEquals(0f, ui.state.gradient.stops.first().position)
        }
    }

    @Test fun hexadecimalEditsPreserveStopAlphaAndNeverChangeTheMainColor() {
        Editor().use { ui ->
            val foreground = ui.state.color
            ui.click(Res.string.gradient_to_alpha)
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
            ui.click(Res.string.background_name)
            assertTrue(ui.state.gradient.stops.isEmpty())
            ui.click(Res.string.gradients_custom)
            assertEquals(stops, ui.state.gradient.stops)
            ui.click(Res.string.gradients_background)
            assertEquals(Color.White.copy(alpha = .5f), Color(ui.state.gradient.stops[1].colorArgb))
        }
    }

    @Test fun shortWindowKeepsDoneVisibleAndScrollsToTheImportAndExportActions() {
        Editor(480, 405).use { ui ->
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
