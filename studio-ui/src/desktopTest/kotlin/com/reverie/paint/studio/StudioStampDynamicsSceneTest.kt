// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePreset
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioStampDynamicsSceneTest {
    private val preset = StampPreset(32f, .85f, .7f, .23f, .6f, .15f)
    private val stamp = StudioStamp("a", "Pen", ImageBitmap(16, 16), 16, 16, preset = preset)
    private val plain = stamp.copy(id = "b", name = "Mask", preset = null)
    private val colorVariation = StampVariation(sizeJitter = .15f, color = StampColor(.11f, .22f, .33f, .44f))
    private val colorful = stamp.copy(id = "c", name = "Chalk", preset = preset.copy(variation = colorVariation))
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

    private fun Panel.hasDynamics() = hasLabel(Res.string.brush_studio_tab_dynamics)

    private fun Panel.hasLabel(resource: StringResource): Boolean {
        val label = runBlocking { getString(resource) }
        return findControl {
            it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == label } == true ||
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
        } != null
    }

    @Test fun curveChangesHistoryAndBaseIndependentlyAndPreservesSensorStrengthsOnReset() {
        val path = StampCurveBrush(history = 17, curvesOpacity = .47f, widthScale = .7f)
        val original = stamp.copy(preset = preset.copy(curveBrush = path))
        state.stamps.restore(listOf(original, colorful), original.id)
        fun live() = assertNotNull(state.stamps.current?.preset?.curveBrush)
        open(860).use { panel ->
            assertFalse(panel.hasLabel(Res.string.brush_studio_tab_color))
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_curve_history))
            assertFalse(panel.hasLabel(Res.string.stamps_scatter_pressure))
            panel.input("17", "123")
            panel.input("47%", "62")
            panel.click(Res.string.stamps_curve_smoothing)
            assertEquals(path.copy(history = 123, curvesOpacity = .62f, smoothing = true), live())
            panel.click(Res.string.stamps_sketch_base)
            assertTrue(live().makeConnection)
            panel.click(Res.string.common_reset)
            assertEquals(StampCurveBrush(widthScale = .7f), live())
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(original, state.stamps.current)
            state.chooseStamp(colorful.id)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_tab_color))
        }
    }

    @Test fun hatchGeometryEditsPreserveFractionalPitchAndRevertWithoutResettingTheBackground() {
        val hatch = StampHatching(separation = 6.1f, originX = -12f)
        val original = stamp.copy(preset = preset.copy(hatching = hatch))
        state.stamps.restore(listOf(original, colorful), original.id)
        fun live() = assertNotNull(state.stamps.current?.preset?.hatching)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_hatch_pitch))
            assertFalse(panel.hasLabel(Res.string.stamps_scatter_pressure))
            assertFalse(panel.hasLabel(Res.string.stamps_hatch_random))
            panel.input("6.10 px", "13.75")
            assertEquals(hatch.copy(separation = 13.75f), live())
            panel.click(Res.string.stamps_hatch_style)
            panel.settleDialog()
            panel.click(Res.string.stamps_hatch_moire)
            panel.settleDialog()
            assertEquals(HatchStyle.Moire, live().style)
            panel.click(Res.string.stamps_hatch_random)
            assertTrue(live().randomCross)
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.brush_studio_color_hue_jitter))
            panel.click(Res.string.stamps_hatch_background)
            assertTrue(live().background)
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            panel.click(Res.string.common_reset)
            assertEquals(StampHatching(background = true), live())
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(original, state.stamps.current)
        }
    }

    @Test fun sketchPagesReplaceDabSpacingAndEditOnlyTheSelectedSection() {
        val sketch = StampSketch(lineWidth = 3, offset = .42f)
        val original = stamp.copy(preset = preset.copy(sketch = sketch))
        state.stamps.restore(listOf(original, colorful), original.id)
        fun live() = assertNotNull(state.stamps.current?.preset?.sketch)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_tip)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_sketch_width))
            assertFalse(panel.hasLabel(Res.string.tip_spacing_editor))
            panel.input("42%", "145")
            panel.click(Res.string.stamps_sketch_circle)
            assertFalse(panel.hasLabel(Res.string.tip_angle_editor))
            val geometry = sketch.copy(offset = 1.45f, simpleMode = true)
            assertEquals(geometry, live())
            panel.click(Res.string.brush_studio_tab_stroke)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.stamps_scatter_pressure))
            panel.click(Res.string.stamps_sketch_magnet)
            val connected = geometry.copy(magnetify = false)
            assertEquals(connected, live())
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.brush_studio_color_hue_jitter))
            panel.click(Res.string.stamps_sketch_random_color)
            panel.click(Res.string.stamps_sketch_random_opacity)
            assertEquals(connected.copy(randomRGB = true, randomOpacity = true), live())
            panel.click(Res.string.common_reset)
            assertEquals(connected, live())
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(original, state.stamps.current)
        }
    }

    @Test fun normalBrushColorPageEditsDirectionAndChannelMappingWithoutChangingOrdinaryDynamics() {
        val normal = StampTangent(sensitivity = .67f, mix = .42f)
        val variation = StampVariation(sizeJitter = .21f)
        val original = stamp.copy(preset = preset.copy(tangent = normal, variation = variation))
        state.stamps.restore(listOf(original, colorful), original.id)
        fun live() = assertNotNull(state.stamps.current?.preset?.tangent)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_engine_tangent))
            assertFalse(panel.hasLabel(Res.string.brush_studio_color_hue_jitter))
            assertFalse(panel.hasLabel(Res.string.stamps_normal_weight))
            panel.input("67%", "70")
            panel.click(Res.string.stamps_normal_source)
            panel.settleDialog()
            panel.click(Res.string.stamps_normal_mix)
            panel.settleDialog()
            panel.input("42%", "61")
            panel.click(Res.string.curves_ch_red)
            panel.settleDialog()
            val negativeZ = panel.text("−Z").boundsInRoot.center
            panel.click(negativeZ.x, negativeZ.y)
            panel.settleDialog()
            assertEquals(StampTangent(StampTangent.Source.Mix, red = 5, sensitivity = .7f, mix = .61f), live())
            panel.click(Res.string.stamps_normal_source)
            panel.settleDialog()
            panel.click(Res.string.stamps_normal_rotation)
            panel.settleDialog()
            assertTrue(panel.hasLabel(Res.string.stamps_normal_rotation_hint))
            assertFalse(panel.hasLabel(Res.string.stamps_normal_weight))
            assertEquals(.61f, live().mix)
            panel.click(Res.string.common_reset)
            panel.settleBrushTab()
            assertEquals(preset.copy(tangent = StampTangent(), variation = variation), state.stamps.current?.preset)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(original, state.stamps.current)
        }
    }

    @Test fun switchingBrushWhileChoosingANormalAxisLeavesBothBrushesIntact() {
        val normal = stamp.copy(preset = preset.copy(tangent = StampTangent()))
        state.stamps.restore(listOf(normal, colorful), normal.id)
        open(470).use { panel ->
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            panel.click(Res.string.curves_ch_green)
            panel.settleDialog()
            panel.text("−X")
            state.chooseStamp(colorful.id)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_color_hue_jitter))
            assertFalse(panel.hasLabel(Res.string.stamps_normal_source))
            assertEquals(listOf(normal, colorful), state.stamps.items)
        }
    }

    @Test fun colorSmudgeSharesTheMainEngineControlsAndRevertingRestoresTheWetSettings() {
        val wet = StampSmudge(length = .67f, colorRate = .52f, radius = .2f)
        val mixer = stamp.copy(preset = preset.copy(smudge = wet))
        state.stamps.restore(listOf(mixer, plain), mixer.id)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_smudge_mode))
            assertFalse(panel.hasLabel(Res.string.brush_studio_paint_thickness))
            panel.click(Res.string.brush_studio_smudge_mode_dulling)
            panel.click(Res.string.brush_studio_smudge_overlay_mode)
            panel.settleBrushTab()
            panel.input("67%", "76")
            assertEquals(wet.copy(mode = 1, overlayMode = true, length = .76f), state.stamps.current?.preset?.smudge)
            panel.click(Res.string.brush_studio_tab_masking)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_masking_smudge_hint))
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleBrushTab()
            assertEquals(mixer, state.stamps.current)
        }
    }

    @Test fun portableColorControlsResetOnlyColorAndWorkbenchRevertRestoresTheImportedMix() {
        state.stamps.restore(listOf(colorful, plain), colorful.id)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.brush_studio_color_source))
            assertFalse(panel.hasLabel(Res.string.brush_studio_color_darken))
            assertTrue(panel.hasLabel(Res.string.stamp_mix_random_hint))
            panel.input("44%", "54")
            panel.click(Res.string.brush_studio_color_pressure_mix)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamp_mix_pressure_hint))
            panel.input("11%", "17")
            panel.input("22%", "28")
            panel.input("33%", "39")
            val color = StampColor(.17f, .28f, .39f, .54f, pressureMix = true)
            assertEquals(colorVariation.copy(color = color), state.stamps.current?.preset?.variation)

            panel.click(Res.string.common_reset)
            panel.settleBrushTab()
            assertEquals(colorVariation.copy(color = StampColor.None), state.stamps.current?.preset?.variation)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals(colorful, state.stamps.current)
        }
    }

    @Test fun switchingBetweenPresetsClosesColorInputAndPlainTipsAndErasersHaveNoColorPage() {
        state.stamps.restore(listOf(colorful, stamp, plain), colorful.id)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_color)
            panel.settleBrushTab()
            val field = panel.text("11%").boundsInRoot.center
            panel.click(field.x, field.y)
            panel.settleDialog()
            panel.type("85")
            assertTrue(state.editingText)
            state.chooseStamp(stamp.id)
            panel.settleBrushTab()
            assertFalse(state.editingText)
            assertTrue(panel.hasLabel(Res.string.brush_studio_color_hue_jitter))
            assertEquals(stamp, state.stamps.current)
            state.chooseStamp(plain.id)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.brush_studio_tab_color))
            state.chooseStamp(colorful.id)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.brush_studio_tab_color))
            assertEquals(colorful, state.stamps.current)
            state.tool = StudioTool.Eraser
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.brush_studio_tab_color))
        }
    }

    private fun Panel.inputSource(sensor: BrushSensor) {
        click(Res.string.stamps_motion_source)
        settleDialog()
        click(sensor.titleRes)
        settleDialog()
    }

    @Test fun timeAndSpeedShareTheSameTargetAndSwitchingPreservesPeriodAndRepeat() {
        val original = stamp.copy(preset = preset.copy(input = preset.input.copy(pressureEnabled = false)))
        state.stamps.restore(listOf(original), original.id)
        val axis = StampAxisChannel.Size
        fun active() = assertNotNull(state.stamps.current?.preset)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.click(Res.string.stamps_motion_open)
            panel.settleBrushTab()
            panel.inputSource(BrushSensor.TIME)
            assertEquals(original, state.stamps.current)
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            panel.input("30 ms", "720")
            panel.click(Res.string.stamps_motion_repeat)
            panel.settleBrushTab()
            val time = active().motion.single()
            assertEquals(BrushSensor.TIME.id, time.option.sensorId)
            assertEquals(720, time.span)
            assertTrue(time.periodic)
            panel.inputSource(BrushSensor.SPEED)
            assertFalse(panel.hasLabel(Res.string.stamps_motion_duration))
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            assertTrue(active().motionCurve(axis, BrushSensor.SPEED).option.enabled)
            assertEquals(time, active().motionCurve(axis, BrushSensor.TIME))
            panel.inputSource(BrushSensor.TIME)
            panel.text("720 ms")
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            assertFalse(active().motionCurve(axis, BrushSensor.TIME).option.enabled)
            assertFalse(panel.hasLabel(Res.string.stamps_motion_repeat))
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            assertEquals(time, active().motionCurve(axis, BrushSensor.TIME))
            assertFalse(active().input.pressureEnabled)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleBrushTab()
            assertEquals(original, state.stamps.current)
        }
    }

    @Test fun importedDistanceOpensOnNarrowPanelsAndRetainsLargeValuesWhenEditingOtherInputs() {
        val axis = StampAxisChannel.Size
        val option = DynamicOptionConfig(axis.name, true, BrushSensor.DISTANCE.id)
        val curve = StampMotionCurve(axis, option, 2400, true)
        val off = preset.copy(input = preset.input.copy(pressureEnabled = false)).withMotionCurve(curve)
        val original = stamp.copy(preset = off)
        state.stamps.restore(listOf(original), original.id)
        open(470).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_motion_distance))
            panel.input("2400 px", "9100")
            panel.inputSource(BrushSensor.FADE)
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            panel.input("1000", "57")
            val edited = assertNotNull(state.stamps.current?.preset)
            assertEquals(curve.copy(span = 9100), edited.motionCurve(axis, BrushSensor.DISTANCE))
            assertEquals(57, edited.motionCurve(axis, BrushSensor.FADE).span)
            assertFalse(edited.needsClock)
        }
    }

    @Test fun tiltCanBeEditedWhilePressureIsOffAndRevertRestoresBothInputs() {
        val off = preset.copy(input = preset.input.copy(pressureEnabled = false))
        val original = stamp.copy(preset = off)
        state.stamps.restore(listOf(original), stamp.id)
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_pen_tilt))
            assertFalse(panel.hasLabel(Res.string.stamps_pen_tilt_hint))
            panel.click(Res.string.layer_expand)
            panel.settleBrushTab()
            assertTrue(panel.hasLabel(Res.string.stamps_pen_tilt_hint))
            panel.click(Res.string.brush_param_size)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_curve_edit)
            panel.settleDialog()
            assertFalse(panel.hasLabel(Res.string.brush_dynamics_strength))
            panel.click(Res.string.brush_sensor_tilt_elevation)
            panel.settleDialog()
            panel.click(Res.string.brush_sensor_tilt_x)
            panel.settleDialog()
            panel.click(Res.string.brush_curve_preset_soft)
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            val edited = assertNotNull(state.stamps.current?.preset)
            val size = edited.tilt.getValue(StampAxisChannel.Size)
            assertEquals(BrushSensor.TILT_X.id, size.sensorId)
            assertEquals(CurvePreset.SOFT.createPoints(), size.points)
            assertEquals(off, edited.copy(tilt = emptyMap()))
            panel.click(Res.string.layer_collapse)
            panel.settleBrushTab()
            assertFalse(panel.hasLabel(Res.string.stamps_pen_tilt_hint))
            assertEquals(edited, state.stamps.current?.preset)
            panel.click(Res.string.brush_studio_revert_changes)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleBrushTab()
            assertEquals(original, state.stamps.current)
        }
    }

    @Test fun theBrushPressureSwitchCanBeReenabledWithoutLosingItsOriginalFloor() {
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_press_enable)
            panel.settleBrushTab()
            val disabled = assertNotNull(state.stamps.current?.preset)
            assertFalse(disabled.input.pressureEnabled)
            assertEquals(1f, disabled.forStroke().sizeMinimum)
            assertEquals(.23f, disabled.sizeMinimum)
            assertFalse(panel.hasLabel(Res.string.stamps_show_curves))
            panel.click(Res.string.brush_studio_press_enable)
            panel.settleBrushTab()
            assertEquals(preset, state.stamps.current?.preset)
            assertTrue(panel.hasLabel(Res.string.stamps_show_curves))
        }
    }

    @Test fun pressureCurveEditingAndQuickSlidersShareTheSameSizeResponse() {
        open(860).use { panel ->
            panel.click(Res.string.brush_studio_tab_dynamics)
            panel.settleBrushTab()
            panel.click(Res.string.stamps_show_curves)
            panel.settleBrushTab()
            panel.click(Res.string.brush_studio_curve_edit)
            panel.settleDialog()
            assertFalse(panel.hasLabel(Res.string.brush_dynamics_strength))
            panel.click(Res.string.brush_curve_preset_soft)
            val points = CurvePreset.SOFT.createPoints()
            val selected = assertNotNull(state.stamps.current?.preset)
            assertEquals(points, selected.pressureOption(StampChannel.Size).points)
            assertEquals(.5f, cursorSizeFraction(.25f, null, selected))
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            panel.click(Res.string.stamps_show_sliders)
            panel.settleBrushTab()
            panel.input("0%", "27")
            val edited = assertNotNull(state.stamps.current?.preset)
            assertEquals(.27f, edited.sizeMinimum)
            assertEquals(.27f, cursorSizeFraction(0f, null, edited))
            assertEquals(.9f, cursorSizeFraction(.75f, null, edited))
            assertEquals(points.drop(1), edited.pressureOption(StampChannel.Size).points.drop(1))
            state.chooseStamp(plain.id)
            panel.settleBrushTab()
            assertFalse(panel.hasDynamics())
            assertEquals(plain, state.stamps.current)
        }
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
