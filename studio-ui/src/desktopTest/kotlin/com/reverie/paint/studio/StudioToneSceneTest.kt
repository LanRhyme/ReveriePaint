// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.StudioTone.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioToneSceneTest {
    private class Editor(
        width: Int = 1350,
        height: Int = 990,
        val state: StudioState = StudioState(),
    ) : AutoCloseable {
        private var visible by mutableStateOf(true)
        var image by mutableStateOf<ImageBitmap?>(null)
        val requests = mutableListOf<StudioTone>()
        val last get() = requests.last()
        var applied: StudioTone? = null
        var cancelled = false
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            if (visible) StudioToneDialog(
                state, image, { requests += it },
                { applied = it; visible = false }, { cancelled = true; visible = false },
            )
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

        private fun label(id: StringResource) = runBlocking { getString(id) }

        fun named(id: StringResource): SemanticsNode {
            val label = label(id)
            return find { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }
        }

        fun click(id: StringResource) {
            val label = label(id)
            val node = find {
                SemanticsActions.OnClick in it && (
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                        it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                    )
            }
            activate(node)
        }

        private fun activate(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun choose(id: StringResource) {
            activate(find { it.getOrNull(SemanticsProperties.Role) == Role.DropdownList })
            click(id)
            render(16)
        }

        fun adjust(id: StringResource, value: Float) {
            assertTrue(named(id).config[SemanticsActions.SetProgress].action?.invoke(value) == true)
            render()
        }

        fun dragCurve(channel: StringResource) {
            val plot = named(channel).boundsInRoot
            val start = plot.center
            val end = start - Offset(0f, plot.height / 5f)
            for (event in listOf(PointerEventType.Press, PointerEventType.Move, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    event, if (event == PointerEventType.Press) start else end,
                    type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
                    button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                )
                render()
            }
        }

        fun previewCenter(): Color {
            val point = named(Res.string.tones_preview).boundsInRoot.center
            time += 16
            return scene.render(time * 1_000_000).use {
                it.toComposeImageBitmap().toPixelMap()[point.x.toInt(), point.y.toInt()]
            }
        }

        override fun close() = scene.close()
    }

    @Test fun renderingAHostPreviewNeverRequestsAnotherAndApplyingDuringCompareUsesTheEdits() {
        Editor().use { ui ->
            assertTrue(ui.state.editingText)
            assertEquals(listOf(StudioTone()), ui.requests)
            for (color in listOf(Color.Red, Color.Blue)) {
                val image = ImageBitmap(120, 60)
                Canvas(image).drawRect(0f, 0f, 120f, 60f, Paint().apply { this.color = color })
                ui.image = image
                ui.render()
                assertEquals(color, ui.previewCenter())
                assertEquals(1, ui.requests.size)
            }
            ui.choose(Res.string.tones_threshold)
            ui.adjust(Res.string.tones_threshold, 137f)
            ui.adjust(Res.string.opacity, 121f)
            val actual = StudioTone.threshold(137).copy(opacity = 121)
            assertEquals(actual, ui.last)
            ui.click(Res.string.tones_original)
            assertEquals(StudioTone(), ui.last)
            ui.click(Res.string.tones_result)
            assertEquals(actual, ui.last)
            ui.click(Res.string.tones_original)
            ui.click(Res.string.tones_apply)
            assertEquals(actual, ui.applied)
            assertFalse(ui.cancelled)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun realCurveGesturesEditOnlyTheirChannelAndSupportPointRemovalAndReset() {
        Editor().use { ui ->
            ui.click(Res.string.curves_ch_red)
            ui.dragCurve(Res.string.curves_ch_red)
            val channels = assertIs<Curves>(ui.last.adjustment).channels
            assertEquals(listOf(2, 3, 2, 2), channels.map { it.size })
            val mapped = ui.last.table()[128]
            assertTrue((mapped shr 16 and 255) > 160)
            assertEquals(0x8080, mapped and 0xffff)
            ui.click(Res.string.curves_delete_point)
            assertEquals(StudioTone(), ui.last)
            ui.click(Res.string.curves_ch_blue)
            ui.dragCurve(Res.string.curves_ch_blue)
            assertTrue((ui.last.table()[128] and 255) > 160)
            ui.click(Res.string.curves_reset_channel)
            assertEquals(StudioTone(), ui.last)
            ui.click(Res.string.cancel)
            assertTrue(ui.cancelled)
            assertNull(ui.applied)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun gradientDirectionIsLocalAndSwitchingModesRetainsEditsUntilReset() {
        val state = StudioState()
        val stops = listOf(GradientColorStop(.1f, 0x110000ff), GradientColorStop(.9f, -1))
        val original = StudioGradient(reverse = true, stops = stops)
        state.gradient = original
        Editor(state = state).use { ui ->
            ui.choose(Res.string.tones_map)
            assertEquals(GradientMap(stops, true), ui.last.adjustment)
            ui.click(Res.string.gradient_reverse_action)
            assertEquals(GradientMap(stops, false), ui.last.adjustment)
            ui.click(Res.string.gradient_preset_deep_sea_blue)
            val mapped = GradientMap(gradientMapPresets[2].stops, false)
            assertEquals(mapped, ui.last.adjustment)
            assertTrue(state.editingText)
            assertSame(original, state.gradient)
            ui.choose(Res.string.tones_levels)
            ui.adjust(Res.string.tones_black, 67f)
            ui.adjust(Res.string.tones_white, 3f)
            ui.adjust(Res.string.tones_gamma, 1.3f)
            assertEquals(Levels(67f, 68f, 1.3f), ui.last.adjustment)
            ui.choose(Res.string.tones_map)
            assertEquals(mapped, ui.last.adjustment)
            ui.click(Res.string.tones_reset)
            assertEquals(GradientMap(stops, true), ui.last.adjustment)
            assertSame(original, state.gradient)
        }
    }

    @Test fun parameterChangesResumeEffectPreviewAndRespectEachModesRanges() {
        Editor().use { ui ->
            ui.choose(Res.string.tones_exposure)
            ui.click(Res.string.tones_original)
            ui.adjust(Res.string.tones_exposure, -.75f)
            ui.adjust(Res.string.tones_gamma, .83f)
            assertEquals(Exposure(-.75f, .83f), ui.last.adjustment)
            ui.choose(Res.string.tones_posterize)
            ui.adjust(Res.string.tones_steps, 7f)
            assertEquals(Posterize(7), ui.last.adjustment)
            ui.choose(Res.string.tones_balance)
            ui.adjust(Res.string.tones_cyan_red, -44f)
            ui.adjust(Res.string.tones_magenta_green, 12f)
            ui.adjust(Res.string.tones_yellow_blue, 69f)
            assertEquals(Balance(-44f, 12f, 69f), ui.last.adjustment)
            ui.choose(Res.string.tones_temperature)
            ui.adjust(Res.string.tones_warmth, 23f)
            ui.adjust(Res.string.tones_tint, -19f)
            ui.adjust(Res.string.opacity, 19f)
            assertEquals(StudioTone(Temperature(23, -19), 19), ui.last)
            ui.click(Res.string.tones_reset)
            assertEquals(StudioTone(Temperature()), ui.last)
        }
    }

    @Test fun shortWindowsKeepActionsReachableAndAllowScrollingToOpacity() {
        for (width in listOf(480, 1260)) {
            Editor(width, 405).use { ui ->
                val close = ui.named(Res.string.cancel).boundsInRoot
                assertTrue(close.height > 0)
                val column = ui.find { SemanticsProperties.VerticalScrollAxisRange in it }
                assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
                ui.render(60)
                assertEquals(close, ui.named(Res.string.cancel).boundsInRoot)
                assertTrue(ui.named(Res.string.opacity).boundsInRoot.height > 0)
                ui.adjust(Res.string.opacity, 170f)
                ui.click(Res.string.tones_apply)
                assertEquals(170, ui.applied?.opacity)
            }
        }
    }
}
