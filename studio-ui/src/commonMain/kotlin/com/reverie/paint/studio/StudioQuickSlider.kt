// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.studio.home.revo
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoQuickSlider

/** Both the track and its keypad edit the parameter that owned the pointer down. */
internal class StudioSliderParameter(private val state: StudioState, val slider: PresetSlider) {
    private val owner = state.tool
    val brushId = state.sliderBrushId
    private val stamp = state.stamps.selectedId
    private val tip = state.tip
    val liquify = owner == StudioTool.Liquify
    val shape = owner.shapeType != null
    val size = slider == PresetSlider.SIZE
    val flow = slider == PresetSlider.FLOW

    val minimum: Double
        get() = when {
            flow -> 0.0
            !size -> if (liquify) .05 else owner.opacityTarget.clamp(0.0)
            liquify -> LiquifyOptions.MIN.toDouble()
            shape -> 1.0
            else -> state.brushLimits.minimum
        }
    val maximum: Double
        get() = when {
            !size -> 1.0
            liquify -> LiquifyOptions.MAX.toDouble()
            shape -> 100.0
            else -> state.brushMaximum()
        }
    val value: Double
        get() = when {
            flow -> state.brushFlow.toDouble()
            size && shape -> state.shapeOptions.strokeWidth.toDouble()
            size -> state.cursorDiameter.toDouble()
            liquify -> state.liquify.strength.toDouble()
            else -> state.toolOpacity
        }

    val current: Boolean
        get() = owner == state.tool && brushId == state.sliderBrushId && stamp == state.stamps.selectedId &&
            tip == state.tip

    fun update(value: Double, dragging: Boolean) {
        if (!current || !value.isFinite()) return
        val next = value.coerceIn(minimum, maximum)
        when {
            flow -> state.brushFlow = next.toFloat()
            size && liquify -> state.liquify = state.liquify.copy(size = next.toFloat())
            size && shape -> state.shapeOptions = state.shapeOptions.copy(strokeWidth = next.toFloat())
            size -> state.diameter = next.toFloat()
            liquify -> state.liquify = state.liquify.copy(strength = next.toFloat())
            else -> state.updateToolOpacity(owner, next)
        }
        if (size || flow || !liquify) state.toolPreview.show(size, pinned = dragging, flow = flow)
    }

    fun release() {
        val preview = state.toolPreview
        if (preview.pinned && preview.size == size && preview.flow == flow) preview.release()
    }
}

@Composable
internal fun StudioQuickSlider(
    state: StudioState,
    slider: PresetSlider,
    modifier: Modifier,
    orientation: Orientation,
) = key(state.tool, slider, state.sliderBrushId, state.stamps.selectedId, state.tip) {
    val control = remember(state) { StudioSliderParameter(state, slider) }
    val style = state.appearance.panels
    val min = control.minimum
    val max = control.maximum
    val scale = remember(min, max) { if (control.size) BrushSizeScale(min, max) else null }
    val parameter = control.value
    val fraction = scale?.fraction(parameter) ?: parameter.toFloat()
    val label = when {
        control.flow -> Res.string.tool_rail_flow
        control.size && control.shape -> Res.string.shape_stroke_width
        control.size -> Res.string.tool_rail_brush_size
        control.liquify -> Res.string.liquify_strength
        else -> Res.string.tool_rail_opacity
    }
    val title = stringResource(label)
    val text = if (control.size) quickSliderSize(parameter) else quickSliderPercent(parameter)
    var open by remember { mutableStateOf(false) }
    DisposableEffect(control) { onDispose { control.release() } }
    val drag: (Float) -> Unit = { control.update(scale?.size(it) ?: it.toDouble(), dragging = true) }
    Box(modifier) {
        RevoQuickSlider(
            fraction, drag, title, text,
            modifier = Modifier.fillMaxSize(), orientation = orientation,
            style = style.sliderStyle.revo(), tapered = control.size,
            onClick = { open = true },
            onInteractionEnd = { _, _ -> control.release() },
            tooltip = { visible ->
                PaintingQuickSliderTooltip(
                    visible, orientation == Orientation.Horizontal, state.style.leftHand, text, style.floatingOpacity,
                    if (visible && control.size) parameter.toFloat() * state.viewport.scale * .5f else null,
                )
            },
        )
        if (open) {
            // The host previews key events before Compose dispatches them to the nested number pad.
            DisposableEffect(state) {
                state.editingText = true
                onDispose { state.editingText = false }
            }
            val input = remember(min, max) {
                if (control.size) QuickSliderInput.size(min, max) else QuickSliderInput.percent(min)
            }
            val icon = when (slider) {
                PresetSlider.SIZE -> Res.drawable.ic_brush
                PresetSlider.OPACITY -> Res.drawable.ic_opacity
                PresetSlider.FLOW -> Res.drawable.ic_flow
            }
            PaintingSliderFineTunePopup(
                title = title, icon = painterResource(icon), valueText = text, fraction = fraction,
                onFraction = drag,
                onStep = { control.update(slider.fineStep(control.value, it, min, max), dragging = false) },
                onRelease = { control.release() },
                slider = slider, input = input, parameter = parameter,
                onCommitValue = { control.update(it, dragging = false) },
                formatPreset = slider::formatSlot,
                popupAlpha = style.floatingOpacity, isLeftHand = state.style.leftHand,
                presets = state.sliderSlots(slider), brushId = control.brushId, local = state.useLocalSlots,
                onScopeChange = { local ->
                    if (control.current) control.brushId?.let { state.setSlotScope(it, local) }
                },
                onEditSlot = { index, value -> if (control.current) state.editSlot(slider, index, value) },
            ) {
                control.release()
                open = false
            }
        }
    }
}
