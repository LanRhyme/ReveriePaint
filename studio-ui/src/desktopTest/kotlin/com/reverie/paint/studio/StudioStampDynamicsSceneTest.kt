// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioStampDynamicsSceneTest {
    private val preset = StampPreset(32f, .85f, .7f, .23f, .6f, .15f)
    private val stamp = StudioStamp("a", "Pen", ImageBitmap(16, 16), 16, 16, preset = preset)
    private val plain = stamp.copy(id = "b", name = "Mask", preset = null)
    private val state = StudioState().apply { stamps.restore(listOf(stamp, plain), stamp.id) }

    private fun open(width: Int) = Panel(width, 1080) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) { StudioBrushWorkbench(state, {}) }
    }

    private fun Panel.input(value: String, newValue: String) {
        val point = text(value).boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
        type(newValue)
        click(Res.string.confirm)
        settleDialog()
    }

    private fun Panel.hasDynamics(): Boolean {
        val label = runBlocking { getString(Res.string.brush_studio_tab_dynamics) }
        return findControl {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == label } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        } != null
    }

    @Test fun workbenchAppliesAndRevertsImportedPressureJitterAndScatterTogether() {
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.input("23%", "11")
            panel.click(Res.string.brush_studio_geo_auto_rotate)
            panel.click(Res.string.brush_studio_tip_flip_y)
            val variation = StampVariation(followDirection = true, flipYJitter = true)
            val expected = preset.copy(sizeMinimum = .11f, variation = variation)
            assertEquals(expected, state.stamps.current?.preset)

            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            panel.input("1", "6")
            panel.click(Res.string.stamps_scatter_pressure)
            assertEquals(
                expected.copy(variation = variation.copy(scatterCount = 6, scatterPressure = true)),
                state.stamps.current?.preset,
            )
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(stamp, state.stamps.current)
        }
    }

    @Test fun changingStampAlsoClosesThePreviousSpacingEditor() {
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_tip)
            panel.settleBrushTab()
            val point = panel.text("25%").boundsInRoot.center
            panel.click(point.x, point.y)
            panel.settleDialog()
            assertTrue(state.editingText)
            panel.type("61")
            state.chooseStamp(plain.id)
            panel.settleBrushTab()
            assertFalse(state.editingText)
            assertEquals(plain, state.stamps.current)
        }
    }

    @Test fun changingBrushWithANumericInputOpenNeverAffectsTheNextTip() {
        open(860).use { panel ->
            assertTrue(panel.hasDynamics())
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            val point = panel.text("23%").boundsInRoot.center
            panel.click(point.x, point.y)
            panel.settleDialog()
            panel.type("87")
            state.chooseStamp(plain.id)
            panel.settleBrushTab()
            assertFalse(panel.hasDynamics())
            assertFalse(state.editingText)
            assertEquals(plain, state.stamps.current)
            state.chooseStamp(stamp.id)
            panel.settleBrushTab()
            assertTrue(panel.hasDynamics())
            assertEquals(stamp, state.stamps.current)
            state.tool = StudioTool.Eraser
            panel.settleBrushTab()
            assertFalse(panel.hasDynamics())
        }
    }
}
