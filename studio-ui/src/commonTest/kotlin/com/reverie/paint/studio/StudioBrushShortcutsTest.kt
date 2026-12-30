// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioBrushShortcutsTest {
    private val state = StudioState()
    private fun press(action: InkAction) = state.activate(action) { fail() }

    @Test fun mobileBindingsRoundTripWithoutTakingAnyExistingKey() {
        val actions = listOf(
            "brush_prev_preset" to InkAction.PreviousPreset, "brush_next_preset" to InkAction.NextPreset,
            "brush_rotate_left" to InkAction.RotateTipLeft, "brush_rotate_right" to InkAction.RotateTipRight,
            "brush_rotate_reset" to InkAction.ResetTipAngle, "brush_opacity_full" to InkAction.FullOpacity,
            "brush_opacity_half" to InkAction.HalfOpacity,
        )
        val bindings = actions.mapIndexed { i, (key, action) ->
            assertTrue(StudioShortcuts.Default.keys(action).isEmpty())
            "$key\tF${i + 2}"
        }
        val mapped = assertNotNull(StudioShortcuts.Default.merge(bindings.joinToString("\n")))
        val restored = StudioShortcuts.decode(mapped.encode())
        actions.forEachIndexed { i, (_, action) -> assertEquals(action, restored.owner("F${i + 2}")) }
    }

    @Test fun presetsUseFullCatalogOrderAndWaitForTheEngineToPublishTheChoice() {
        state.presets.names = listOf("A.kpp", "B.kpp")
        state.presets.catalog = BrushCatalog(
            copies = mapOf("copy" to BrushCopy("Mine", "A.kpp"), "missing" to BrushCopy("Lost", "C.kpp")),
            order = listOf("missing", "B.kpp", "copy"),
        )
        val requests = mutableListOf<String>()
        state.presets.select = { requests += it }
        press(InkAction.PreviousPreset)
        assertNull(state.activePreset)
        val preset = StudioPreset("B.kpp", .6f, 25f, .5f)
        state.activePreset = preset
        press(InkAction.PreviousPreset)
        press(InkAction.NextPreset)
        state.busy = true
        press(InkAction.NextPreset)
        assertEquals(listOf("B.kpp", "A.kpp", "copy"), requests)
        assertSame(preset, state.activePreset)
    }

    @Test fun fallbackCyclesPanelTipsWithTheSameSizes() {
        state.eraser.opacity = .3f
        state.tool = StudioTool.Eraser
        press(InkAction.NextPreset)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(BrushTip.Soft, state.tip)
        assertEquals(BrushTip.Soft.diameter, state.requestedBrushDiameter)
        assertEquals(.3f, state.eraser.opacity)
        repeat(2) { press(InkAction.PreviousPreset) }
        assertEquals(BrushTip.Pigment, state.tip)
        press(InkAction.NextPreset)
        assertEquals(BrushTip.Round, state.tip)
    }

    @Test fun fixedOpacityUsesTheActiveControlWithoutTouchingFlow() {
        state.brushOpacity = .27f
        state.brushFlow = .4f
        for (tool in listOf(StudioTool.Fill, StudioTool.LinearGradient, StudioTool.Eraser, StudioTool.Smudge)) {
            state.tool = tool
            press(InkAction.HalfOpacity)
            assertEquals(.5, state.toolOpacity)
            assertEquals(.27f, state.brushOpacity)
            press(InkAction.FullOpacity)
            assertEquals(1.0, state.toolOpacity)
        }
        state.tool = StudioTool.Brush
        press(InkAction.HalfOpacity)
        assertEquals(.5f, state.brushOpacity)
        assertEquals(.4f, state.brushFlow)
        assertTrue(state.toolPreview.visible)
        assertFalse(state.toolPreview.flow)
    }

    @Test fun signedTipAnglesWrapAndDoNotRotateTheCanvasOrChangeSpacing() {
        state.kritaAvailable = true
        state.tip = BrushTip.Krita
        state.autoTip = state.autoTip.copy(angle = 175.5f)
        press(InkAction.RotateTipRight)
        assertEquals(-169.5f, state.autoTip.angle)
        val preset = StudioPreset("A.kpp", .7f, -170f, .2f)
        state.activePreset = preset
        press(InkAction.RotateTipLeft)
        assertEquals(preset.copy(angle = 175f), state.activePreset)
        press(InkAction.ResetTipAngle)
        assertEquals(preset.copy(angle = 0f), state.activePreset)
        assertEquals(-169.5f, state.autoTip.angle)
        assertEquals(0f, state.viewport.view.rotation)
    }

    @Test fun rasterMaskRespectsToolAndUnsupportedTipsStayUnchanged() {
        val original = state.rasterSurface
        press(InkAction.RotateTipRight)
        assertEquals(original, state.rasterSurface)
        assertEquals(Res.string.shortcut_unavailable, state.actions.message)
        state.rasterSurface = original.copy(masking = true)
        press(InkAction.RotateTipLeft)
        assertEquals(345f, state.rasterSurface.angle)
        state.tool = StudioTool.Eraser
        state.eraser.surface = original.copy(masking = true, angle = 355f)
        press(InkAction.RotateTipRight)
        assertEquals(10f, state.eraser.surface.angle)
        press(InkAction.ResetTipAngle)
        assertEquals(0f, state.eraser.surface.angle)
        assertEquals(345f, state.rasterSurface.angle)
    }

    @Test fun switchingPresetsWaitsForReleaseAndRepeatsMoreSlowlyThanRotation() {
        val keys = state.keyboard
        keys.down(StudioTool.Brush)
        assertFalse(keys.accept(Key.F2, InkAction.NextPreset, 0L))
        press(InkAction.PreviousPreset)
        assertEquals(BrushTip.Round, state.tip)
        keys.up()
        assertTrue(keys.accept(Key.F2, InkAction.NextPreset, 1L))
        assertFalse(keys.accept(Key.F2, InkAction.NextPreset, 200L))
        assertTrue(keys.accept(Key.F2, InkAction.NextPreset, 201L))
        keys.release(Key.F2, 202L)
        assertTrue(keys.accept(Key.F3, InkAction.RotateTipRight, 203L))
        assertFalse(keys.accept(Key.F3, InkAction.RotateTipRight, 252L))
        assertTrue(keys.accept(Key.F3, InkAction.RotateTipRight, 253L))
        keys.release(Key.F3, 254L)
        assertTrue(keys.accept(Key.F4, InkAction.ResetTipAngle, 255L))
        assertFalse(keys.accept(Key.F4, InkAction.ResetTipAngle, 955L))
    }
}
