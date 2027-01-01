// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.CurvePreset
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PresetSlider
import kotlin.test.*

class StudioStampInputTest {
    private val flow = PresetSlider.FLOW
    private val plain = StudioStamp("plain", "Mask", ImageBitmap(2, 2), 2, 2)
    private val settings = DefaultStampInput.copy(
        minSizeLimit = 7.0, maxSizeLimit = 312.0, useLocalSlots = true, slots = mapOf(flow to List(9) { null }),
    )
    private val inkTip = plain.copy(
        id = "ink", name = "Ink", preset = StampPreset(600f, 1f, 1f, 0f, 1f, 1f, input = settings),
    )
    private val state = StudioState().apply {
        stamps.restore(listOf(plain, inkTip), null)
        brushSizeScalesWithCanvas = false
        chooseStamp(inkTip.id)
    }

    @Test fun panelEvasionUsesTheActiveStampResponseOnlyForItsOwnStroke() {
        state.viewport.resize(750, 690, 750, 690, fitToEdges = true)
        state.appearance.autoHidePanelsOnStroke = true
        val tracker = state.panelEvasion
        val panel = StrokePanel().apply { bounds = Rect(375f, 300f, 415f, 360f) }
        tracker.panels.add(panel)
        fun begin(preset: StampPreset?) {
            tracker.begin(300f, 330f, .05f, 1f, 100f, null, state.guides.config, preset)
        }
        val fixed = StampPreset(100f, 1f, 1f, 1f, 1f, 1f)
        begin(fixed)
        assertEquals(PanelFade.Near, panel.fade)
        tracker.cancel()
        begin(null)
        assertEquals(PanelFade.Reset, panel.fade)
        tracker.move(300f, 330f, 1f, 300f, 330f)
        assertEquals(PanelFade.Near, panel.fade)
        tracker.up()
        begin(fixed.copy(sizeMinimum = .1f))
        assertEquals(PanelFade.Reset, panel.fade)
        tracker.cancel()
    }

    @Test fun maskAndEraserKeepGlobalBanksAndOnlyTheSelectedBrushSeesItsInputEdits() {
        val global = state.globalSliderSlots
        val catalog = state.presets.catalog
        assertEquals(inkTip.id, state.sliderBrushId)
        assertTrue(state.useLocalSlots)
        assertEquals(List(9) { null }, state.sliderSlots(flow))
        state.editSlot(flow, -1, .31)
        assertEquals(.31, state.sliderSlots(flow).first())
        state.tool = StudioTool.Eraser
        assertFalse(state.editStampInput(inkTip.id) { it.copy(taper = .75f) })
        assertFalse(state.useLocalSlots)
        assertEquals(flow.defaults, state.sliderSlots(flow))
        state.setSlotScope(inkTip.id, false)
        state.chooseStamp(plain.id)
        assertNull(state.sliderBrushId)
        assertEquals(flow.defaults, state.sliderSlots(flow))
        assertFalse(state.editStampInput(inkTip.id) { it.copy(streamline = .5f) })
        state.chooseStamp(inkTip.id)
        assertEquals(.31, state.sliderSlots(flow).first())
        state.setSlotScope(inkTip.id, false)
        assertFalse(state.useLocalSlots)
        assertEquals(flow.defaults, state.sliderSlots(flow))
        state.setSlotScope(inkTip.id, true)
        assertEquals(.31, state.sliderSlots(flow).first())
        assertEquals(global, state.globalSliderSlots)
        assertEquals(catalog, state.presets.catalog)
    }

    @Test fun customLimitsAndSmoothingCanBeEditedAndRevertedWithoutChangingTheLibrary() {
        val initial = BrushWorkbenchSnapshot(state)
        val manager = StudioBrushLibrary(state)
        assertEquals(settings.limits, state.brushLimits)
        assertEquals(312f, state.diameter)
        manager.setSizeLimits(inkTip.id, minimum = 10.0, maximum = 270.0)
        assertEquals(270f, state.diameter)
        state.diameter = 1f
        assertEquals(10f, state.diameter)
        state.brushSizeScalesWithCanvas = true
        manager.setSizeLimits(inkTip.id, maximum = 90.0)
        assertEquals(270.0, state.brushLimits.maximum)
        state.brushSizeScalesWithCanvas = false
        val filter = BrushSmoothing(BrushSmoothing.PIXEL)
        assertTrue(state.editStampInput(inkTip.id) { it.copy(streamline = .75f, taper = .5f, smoothing = filter) })
        val edited = assertNotNull(state.stamps.current?.preset).input
        assertEquals(filter, edited.effectiveSmoothing(state.smoothing))
        assertEquals(.75, edited.copy(smoothing = null).effectiveSmoothing(BrushSmoothing()).strength)
        assertTrue(initial.changed(state))
        assertTrue(state.presets.catalog.sizeLimits.isEmpty())
        initial.revert(state)
        assertFalse(initial.changed(state))
        assertEquals(inkTip, state.stamps.current)
        assertEquals(312f, state.diameter)
        state.chooseStamp(plain.id)
        manager.setSizeLimits(inkTip.id, minimum = 20.0)
        assertEquals(DefaultStampInput.limits, state.brushLimits)
        state.chooseStamp(inkTip.id)
        assertEquals(settings.limits, state.brushLimits)
    }

    @Test fun disablingPressureIsReversibleEvenWithAZeroFullPressureEndpoint() {
        val peak = DynamicOptionConfig("Size", true, points = CurvePreset.PEAK.createPoints())
        val source = assertNotNull(inkTip.preset).withPressureCurve(StampChannel.Size, peak)
        state.stamps.editPreset(inkTip.id) { source }
        assertEquals(0f, cursorSizeFraction(1f, null, source))
        assertTrue(state.editStampInput(inkTip.id) { it.copy(pressureEnabled = false) })
        val disabled = assertNotNull(state.stamps.current)
        assertEquals(1f, cursorSizeFraction(.1f, null, disabled.preset))
        assertTrue(assertNotNull(disabled.forStroke().preset).curves.isEmpty())
        assertEquals(peak, disabled.preset?.curves?.get(StampChannel.Size))
        assertTrue(state.editStampInput(inkTip.id) { it.copy(pressureEnabled = true) })
        assertEquals(source, state.stamps.current?.forStroke()?.preset)
        assertFalse(state.editStampInput(inkTip.id) { it.copy(pressureCurve = 4) })
        assertFalse(state.editStampInput(inkTip.id) { it.copy(streamline = Float.NaN) })
        assertFalse(state.editStampInput(inkTip.id) { it.copy(slots = mapOf(flow to listOf(1.0))) })
        assertEquals(source, state.stamps.current?.preset)
    }
}
