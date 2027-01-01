// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioColorDropSceneTest {
    private val fills = mutableListOf<Pair<Int, Int>>()
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) = fail("The swatch must keep pointer capture")
        override fun move(x: Float, y: Float, pressure: Float, time: Long, isStylus: Boolean, tilt: PenTilt) = Unit
        override fun up() = fail("Dropping a color must not end a stroke")
        override fun cancel() = Unit
        override fun dropColor(x: Int, y: Int) { fills += x to y }
    }

    private fun setup(mode: WorkspaceMode) = StudioState().apply {
        applyStyle(StudioLayoutStyle(mode))
        appearance.speed = UiAnimationSpeed.OFF
        color = Color.Red
        secondaryColor = Color.Blue
        document = StudioDocument(
            800, 460, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false,
        )
    }

    private fun workspace(state: StudioState) = Panel(1120, 680) {
        StudioTheme(state, painting = true) {
            StudioWorkspace(state, "Ink", ColorPainter(Color.Black), input, {}, {}, {})
        }
    }

    private fun Panel.swatch(rail: Boolean): Offset {
        val text = runBlocking { getString(if (rail) Res.string.panel_color else Res.string.palette_swap) }
        return control { it.getOrNull(SemanticsActions.OnClick)?.label == text }.boundsInRoot.center
    }

    private fun Panel.drag(start: Offset, end: Offset, beforeRelease: () -> Unit = {}) {
        pointer(PointerEventType.Press, start)
        pointer(PointerEventType.Move, start + (end - start) * .45f)
        pointer(PointerEventType.Move, end)
        beforeRelease()
        pointer(PointerEventType.Release, end)
    }

    @Test fun bothRailsDropThroughTheLiveViewAndStillOpenTheColorPanelOnClick() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            fills.clear()
            val state = setup(mode)
            workspace(state).use { panel ->
                val start = panel.swatch(rail = true)
                state.viewport.rotate(clockwise = true)
                state.viewport.mirror()
                val target = state.panelEvasion.origin + state.viewport.docToScreen(Offset(385.5f, 215.5f))
                panel.drag(start, target)
                assertEquals(listOf(385 to 215), fills, mode.name)
                assertFalse(state.panelVisible(DockItem.COLOR))
                panel.click(start.x, start.y)
                panel.settleDialog()
                assertTrue(state.panelVisible(DockItem.COLOR))
                val pair = panel.swatch(rail = false)
                panel.drag(pair, target)
                assertEquals(listOf(385 to 215, 385 to 215), fills, mode.name)
                assertEquals(Color.Red, state.color)
                panel.click(pair.x, pair.y)
                assertEquals(Color.Blue, state.color)
            }
        }
    }

    @Test fun studioRejectsCoveredPixelsOutsideTheCanvasAndAnObsoleteTarget() {
        val state = setup(WorkspaceMode.STUDIO)
        state.workspace = Workspace(
            DockItem.CANVAS.single(),
            listOf(DockWindow(DockItem.COLOR.single(), DockRect(160f, 100f, 285f, 430f))),
        )
        workspace(state).use { panel ->
            val start = panel.swatch(rail = false)
            val inside = state.panelEvasion.origin + state.viewport.docToScreen(Offset(487.5f, 201.5f))
            panel.drag(start, start + Offset(-80f, 100f))
            panel.drag(start, Offset(-12f, 100f))
            panel.drag(start, inside) { state.document = state.document.copy(active = -1) }
            state.document = state.document.copy(active = 0)
            panel.drag(start, inside) { state.color = Color.Green }
            assertEquals(emptyList(), fills)
            panel.drag(start, inside)
            assertEquals(listOf(487 to 201), fills)
            assertEquals(Color.Green, state.color)
        }
    }
}
