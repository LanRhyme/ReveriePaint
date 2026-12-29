// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.UiAnimationSpeed
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.workspace.PaletteAnchor
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioQuickColorPageTest {
    private val state = StudioState().apply {
        appearance.speed = UiAnimationSpeed.OFF
        colorTab = StudioColorTab.Harmony
    }

    private fun page() = Panel(240, 220) {
        StudioTheme(state, painting = true) { StudioQuickColorPage(state, state.quickColorTab) }
    }

    @Test fun achromaticHueSurvivesTabSwitchAndExternalChangesUpdateTheSliders() {
        state.color = Color.Gray
        state.quickColorTab = 3
        page().use { panel ->
            val h = panel.text("H").boundsInRoot
            panel.click(110f, h.center.y)
            val angle = panel.control { config ->
                config.getOrNull(SemanticsProperties.Text)?.any { it.text.endsWith("°") } == true
            }.config[SemanticsProperties.Text].first().text.removeSuffix("°").toFloat()
            assertTrue(angle in 155f..205f, angle.toString())
            assertEquals(Color.Gray.toArgb(), state.color.toArgb())
            state.quickColorTab = 1
            panel.settleBrushTab()
            panel.pointer(PointerEventType.Press, Offset(183f, 82f))
            val ink = state.color
            assertEquals(Color.Gray, state.previousColor)
            panel.pointer(PointerEventType.Move, Offset(235f, 5f))
            panel.pointer(PointerEventType.Release, Offset(235f, 5f))
            assertNotEquals(ink, state.color)
            val live = Hsv.from(state.color, 0f)
            assertEquals(angle, live.hue, 1f)
            assertTrue(live.saturation > .9f && live.value > .9f, live.toString())
            assertEquals(Color.Gray, state.previousColor)
            state.quickColorTab = 3
            state.selectColor(Color.Blue)
            panel.settleBrushTab()
            panel.text("240°")
            panel.text("#0000FF")
            assertEquals(StudioColorTab.Harmony, state.colorTab)
        }
    }

    @Test fun swappingToGrayResetsTheLocalHueAndDraggingPreservesTheSecondaryColor() {
        state.color = Color.Blue
        state.secondaryColor = Color.Gray
        state.quickColorTab = 3
        Panel(260, 330) { StudioTheme(state, painting = true) { StudioQuickColor(state) } }.use { panel ->
            panel.text("240°")
            panel.click(Res.string.palette_swap)
            panel.settleDialog()
            panel.text("0°")
            assertEquals(Color.Blue, state.secondaryColor)
            assertEquals(Color.Blue, state.previousColor)
            panel.click(125f, panel.text("H").boundsInRoot.center.y)
            assertEquals(Color.Gray.toArgb(), state.color.toArgb())
            assertEquals(Color.Gray, state.previousColor)
            assertEquals(Color.Blue, state.secondaryColor)
        }
    }

    @Test fun compactSliderLabelsTrackTheSelectedModelAndWheelChangesTheBrushColor() {
        state.color = Color.Red
        state.quickColorTab = 3
        page().use { panel ->
            for ((model, label) in listOf("hsv" to "V", "hsl" to "L", "hsy" to "Y'", "v-hsv" to "V")) {
                state.colorModel = model
                panel.settleDialog()
                panel.text(label)
                panel.text("#FF0000")
            }
            state.colorModel = "hsv"
            state.quickColorTab = 0
            panel.settleBrushTab()
            panel.click(120f, 110f)
            assertNotEquals(Color.Red.toArgb(), state.color.toArgb())
            assertEquals(Color.Red.toArgb(), state.previousColor.toArgb())
        }
    }

    @Test fun temporaryPanelInRailLayoutsClampsThePointerAndFitsSmallHosts() {
        val host = IntSize(1600, 1200)
        val panel = IntSize(424, 574)
        val placement = QuickColorPlacement()
        fun at(pointer: PaletteAnchor?) = placement.position(host, panel, 2f, pointer)
        assertEquals(IntOffset.Zero, at(PaletteAnchor(20f, 12f)))
        assertEquals(IntOffset(200, 180), at(PaletteAnchor(310f, 300f)))
        assertEquals(IntOffset(1176, 626), at(PaletteAnchor(1590f, 1180f)))
        assertEquals(IntOffset(588, 313), at(null))
        val small = IntSize(180, 140)
        assertEquals(IntOffset.Zero, placement.position(small, small, 1f, null))
    }
}
