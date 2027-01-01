// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.GradientHandleId
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioGradientPanelSceneTest {
    private fun state(mode: WorkspaceMode = WorkspaceMode.STUDIO) = StudioState().apply {
        applyStyle(StudioLayoutStyle(mode))
        appearance.speed = UiAnimationSpeed.OFF
        document = StudioDocument(
            640, 420, listOf(StudioLayer(1L, "Ink", true, false, 255)),
            active = 0, canUndo = false, canRedo = false, modified = false,
        )
        color = Color.Red
        secondaryColor = Color.Blue
        tool = StudioTool.LinearGradient
    }

    private fun StudioState.beginDraft() {
        gradientDraft.begin(Offset(100f, 100f), GradientHandleId.NONE)
        gradientDraft.move(Offset(220f, 100f))
    }

    private fun Panel.button(id: StringResource): SemanticsNode? {
        val label = runBlocking { getString(id) }
        return findControl {
            SemanticsActions.OnClick in it &&
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        }
    }

    @Test fun everyWorkspaceCanAdjustAcceptAndDiscardThePendingGradient() {
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                fail("A gradient toolbar click reached the canvas")
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }
        for (mode in WorkspaceMode.entries) {
            val state = state(mode)
            val events = mutableListOf<Boolean>()
            state.onGradientFinish = { events += it; state.gradientDraft.clear() }
            Panel(1240, 750) {
                StudioTheme(state, painting = true) {
                    StudioWorkspace(state, "Ink", ColorPainter(Color.Black), input, {}, {}, {})
                }
            }.use { panel ->
                assertNull(panel.button(Res.string.confirm))
                state.beginDraft()
                state.gradientDraft.release(false)
                panel.settleDialog()
                panel.click(Res.string.gradient_reverse)
                assertTrue(state.gradient.reverse, mode.name)
                panel.click(Res.string.confirm)
                assertEquals(listOf(true), events, mode.name)
                assertFalse(state.gradientDraft.active)
                state.beginDraft()
                state.gradientDraft.release(false)
                panel.settleDialog()
                panel.click(Res.string.cancel)
                assertEquals(listOf(true, false), events, mode.name)
                assertFalse(state.gradientDraft.active)
                assertNull(panel.button(Res.string.cancel))
            }
        }
    }

    @Test fun customSourceAndPreviewSnapshotTheInksAndOpenTheFullEditor() {
        val state = state()
        state.beginDraft()
        state.gradientDraft.release(false)
        Panel(900, 700) {
            StudioTheme(state, painting = true) {
                StudioGradientPanel(state)
                if (state.editingGradient) StudioGradientDialog(state, { state.editingGradient = false }, {}, {})
            }
        }.use { panel ->
            panel.click(Res.string.gradient_dynamic_fg_bg)
            panel.click(Res.string.gradient_dynamic_fg_trans)
            assertTrue(state.fadeToTransparent)
            panel.click(Res.string.gradients_preview)
            panel.settleDialog()
            assertTrue(state.editingGradient)
            assertEquals(Color.Red.toArgb(), state.gradient.stops.first().colorArgb)
            assertEquals(0, state.gradient.stops.last().colorArgb ushr 24)
            panel.click(Res.string.gradients_done)
            panel.settleDialog()
            assertFalse(state.editingGradient)
            panel.click(Res.string.gradient_custom_presets)
            panel.click(Res.string.gradient_dynamic_fg_bg)
            assertFalse(state.fadeToTransparent)
            assertTrue(state.gradient.stops.isEmpty())
            panel.click(Res.string.gradient_dynamic_fg_bg)
            panel.click(Res.string.gradient_custom_presets)
            panel.settleDialog()
            assertTrue(state.editingGradient)
            state.secondaryColor = Color.Green
            assertEquals(Color.Blue.toArgb(), state.gradient.stops.last().colorArgb)
            assertTrue(state.gradientDraft.active)
        }
    }

    @Test fun allFiveShapesRepeatAndOpacityAreLiveWithoutTouchingBrushOpacity() {
        val state = state()
        val brush = state.opacity
        val shapes = listOf(
            Res.string.gradient_type_linear, Res.string.gradient_type_radial, Res.string.gradient_type_angle,
            Res.string.gradient_type_symmetric, Res.string.gradient_type_diamond,
        )
        state.beginDraft()
        state.gradientDraft.release(false)
        Panel(900, 550) {
            StudioTheme(state, painting = true) { StudioGradientPanel(state) }
        }.use { panel ->
            for (next in listOf(1, 2, 3, 4, 0)) {
                panel.click(shapes[state.gradient.kind])
                panel.click(shapes[next])
                assertEquals(next, state.gradient.kind)
                assertEquals(next == 1, state.tool == StudioTool.RadialGradient)
            }
            panel.click(Res.string.selection_props)
            panel.settleDialog()
            panel.click(Res.string.gradient_repeat_none)
            panel.click(Res.string.gradient_repeat_mirror)
            assertEquals(2, state.gradient.repeat)
            val value = panel.text("100%").boundsInRoot.center
            panel.click(value.x, value.y)
            val digit = panel.text("7").boundsInRoot.center
            panel.click(digit.x, digit.y)
            // The number pad and the draft each have an OK button.
            val confirm = runBlocking { getString(Res.string.confirm) }
            val pad = panel.control {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(confirm) == true &&
                    SemanticsProperties.Text !in it
            }
            panel.click(pad.boundsInRoot.center.x, pad.boundsInRoot.center.y)
            panel.settleDialog()
            assertEquals(.07f, state.gradient.opacity)
            assertEquals(brush, state.opacity)
            assertTrue(state.gradientDraft.active)
        }
    }

    @Test fun blendMenuAndDitherUpdateTheSameDraftInAndroidOrder() {
        val modes = listOf(
            "normal" to Res.string.brush_studio_blend_normal,
            "multiply" to Res.string.brush_studio_blend_multiply,
            "screen" to Res.string.brush_studio_blend_screen,
            "overlay" to Res.string.brush_studio_blend_overlay,
            "soft_light" to Res.string.brush_studio_blend_soft_light,
            "hard_light" to Res.string.brush_studio_blend_hard_light,
            "dodge" to Res.string.brush_studio_blend_dodge,
            "burn" to Res.string.brush_studio_blend_burn,
        )
        val labels = runBlocking { modes.map { getString(it.second) } }
        val dither = runBlocking { getString(Res.string.gradient_dither) }
        val state = state()
        val previews = mutableListOf<StudioGradient>()
        state.onGradientStyleChanged = { previews += state.gradient }
        state.gradient = StudioGradient(reverse = true, opacity = .67f)
        val original = state.gradient
        state.beginDraft()
        state.gradientDraft.release(false)
        Panel(900, 720) {
            StudioTheme(state, painting = true) {
                ObserveGradientStyle(state)
                StudioGradientPanel(state)
            }
        }.use { panel ->
            panel.click(Res.string.selection_props)
            panel.settleDialog()
            assertEquals(LayerMode.Normal, state.gradient.blendMode)
            val repeat = assertNotNull(panel.button(Res.string.gradient_repeat_none)).boundsInRoot
            val blend = assertNotNull(panel.button(modes.first().second)).boundsInRoot
            val chip = panel.text(dither)
            assertTrue(repeat.right < blend.left && blend.right < chip.boundsInRoot.left)
            assertTrue(chip.config[SemanticsProperties.Selected])
            panel.click(Res.string.gradient_dither)
            assertFalse(panel.text(dither).config[SemanticsProperties.Selected])
            assertEquals(original.copy(dither = false), previews.last())

            for (index in modes.indices) {
                panel.click(modes[index].second)
                if (index == 0) {
                    val menu = assertNotNull(panel.text(labels[1]).parent)
                    val rows = menu.children.sortedBy { it.boundsInRoot.top }.mapNotNull {
                        it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                    }
                    assertEquals(labels, rows)
                }
                val (id, item) = modes[(index + 1) % modes.size]
                panel.click(item)
                assertEquals(id, state.gradient.blendMode.id)
                assertEquals(original.copy(blendMode = state.gradient.blendMode, dither = false), previews.last())
            }
            panel.click(Res.string.selection_collapse)
            panel.click(Res.string.selection_props)
            panel.settleDialog()
            assertFalse(panel.text(dither).config[SemanticsProperties.Selected])
            panel.click(Res.string.gradient_dither)
            assertEquals(original, previews.last())
            assertTrue(state.gradientDraft.active)
        }
    }

    @Test fun narrowPanelKeepsActionsVisibleAndDisabledUntilRelease() {
        val state = state()
        state.beginDraft()
        Panel(288, 470) {
            StudioTheme(state, painting = true) { StudioGradientPanel(state) }
        }.use { panel ->
            for (id in listOf(Res.string.confirm, Res.string.cancel)) {
                val button = assertNotNull(panel.button(id))
                assertTrue(button.boundsInRoot.width > 20f)
                assertTrue(SemanticsProperties.Disabled in button.config)
            }
            state.gradientDraft.release(false)
            state.busy = true
            panel.settleDialog()
            assertTrue(SemanticsProperties.Disabled in assertNotNull(panel.button(Res.string.confirm)).config)
            state.busy = false
            panel.settleDialog()
            panel.click(Res.string.cancel)
            assertFalse(state.gradientDraft.active)
        }
    }
}
