// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.quickSliderFixed
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import kotlin.math.roundToInt

/** A layer panel can live in a dock, popup or quick window. All open the same host-owned modal. */
val LocalLayerFilter = staticCompositionLocalOf<((LayerEdit.Node) -> Unit)?> { null }

data class LayerFilterPreview(val node: LayerEdit.Node, val original: Boolean)
data class PixelFilterPlan(val value: Int, val mapping: LayerMapping? = null)
data class PixelFilterPreview(val filter: PixelFilterPlan, val original: Boolean = false)

private val LayerAdjustment.title get() = filterItems.getValue(id).nameRes

private val LayerAdjustment.fields get() = when (this) {
    LayerAdjustment.Hsv, LayerAdjustment.Hsl -> listOf(
        Res.string.filter_param_hue, Res.string.filter_param_sat,
        Res.string.filter_param_bright, Res.string.filter_param_contrast,
    )
    Gaussian -> listOf(Res.string.filter_param_blur_radius)
    MotionBlur -> listOf(Res.string.filter_param_motion_angle, Res.string.filter_param_motion_dist)
    Sharpen -> listOf(Res.string.filter_param_sharpen_amt)
    Mosaic -> listOf(Res.string.filter_param_mosaic_size)
    Edges -> listOf(Res.string.filter_param_sobel_strength)
    Emboss -> listOf(Res.string.filter_param_emboss_depth, Res.string.filter_param_emboss_angle)
    Glitch -> listOf(Res.string.filter_param_glitch_offset)
    Bloom -> listOf(
        Res.string.filter_param_bloom_intensity,
        Res.string.filter_param_bloom_radius,
        Res.string.filter_param_bloom_thresh,
    )
    DropShadow -> listOf(
        Res.string.filter_param_shadow_radius,
        Res.string.filter_param_shadow_dist,
        Res.string.filter_param_shadow_angle,
        Res.string.filter_param_shadow_opacity,
    )
    OilPaint -> listOf(Res.string.filter_param_oil_radius)
    RadialBlur -> listOf(Res.string.filter_param_radial_blur_amt)
    Halftone -> listOf(Res.string.filter_param_halftone_size)
    EdgeGlow -> listOf(
        Res.string.filter_param_edge_glow_strength,
        Res.string.filter_param_edge_glow_radius,
    )
    Defocus -> listOf(Res.string.filter_param_defocus_radius)
    ColorToAlpha -> listOf(Res.string.filter_param_color_to_alpha_tol, Res.string.filter_param_color_to_alpha_smooth)
    Ripple -> listOf(Res.string.filter_param_ripple_amp, Res.string.filter_param_ripple_freq)
    Twirl -> listOf(Res.string.filter_param_twirl_angle, Res.string.filter_param_twirl_radius)
    SurfaceBlur -> listOf(
        Res.string.filter_param_surface_blur_radius,
        Res.string.filter_param_surface_blur_thresh,
    )
    Lineart -> listOf(Res.string.filter_param_lineart_thresh)
    Luminosity, Curves, GradientMap -> emptyList()
    Noise -> listOf(Res.string.filter_param_noise_amt)
    Invert -> listOf(Res.string.filter_param_invert_amt)
    Desaturate -> listOf(Res.string.filter_param_desaturate_amt)
    Balance -> listOf(Res.string.filter_param_cr, Res.string.filter_param_mg, Res.string.filter_param_yb)
    Temperature -> listOf(Res.string.filter_param_temp, Res.string.filter_param_tint)
    Threshold -> listOf(Res.string.filter_param_threshold)
    Posterize -> listOf(Res.string.filter_param_posterize_levels)
    Levels -> listOf(Res.string.filter_param_level_black, Res.string.filter_param_level_white,
        Res.string.filter_param_level_gamma)
    Exposure -> listOf(Res.string.filter_param_exposure, Res.string.filter_param_gamma)
    Shadows -> listOf(Res.string.filter_param_shadow_boost, Res.string.filter_param_highlight_reduce)
    Vibrance -> listOf(Res.string.filter_param_vibrance)
    Scanlines -> listOf(Res.string.filter_param_scanline_spacing, Res.string.filter_param_scanline_intensity)
}

private fun LayerAdjustment.unit(index: Int): String = when (this) {
    Invert, Desaturate, Shadows, Vibrance, Noise -> "%"
    LayerAdjustment.Hsv, LayerAdjustment.Hsl -> if (index == 0) "°" else ""
    Gaussian, Mosaic, Glitch, OilPaint, Halftone, Defocus -> "px"
    MotionBlur, Twirl -> if (index == 0) "°" else "px"
    Emboss -> if (index == 1) "°" else ""
    Bloom, EdgeGlow -> if (index == 1) "px" else ""
    DropShadow -> when (index) {
        2 -> "°"
        3 -> "%"
        else -> "px"
    }
    ColorToAlpha -> if (index == 0) "%" else ""
    SurfaceBlur, Ripple -> if (index == 0) "px" else ""
    Scanlines -> if (index == 0) "px" else "%"
    Exposure -> if (index == 0) " EV" else ""
    else -> ""
}

private fun LayerAdjustment.label(index: Int, value: Int): String {
    val sign = if (this != Twirl && ranges[index].first < 0 && value >= 0) "+" else ""
    val scale = stepsPerUnit(index)
    val text = when (scale) {
        1 -> value.toString()
        10 -> (value.toDouble() / scale).toString()
        else -> quickSliderFixed(value.toDouble() / scale, 2)
    }
    return sign + text + unit(index)
}

@Composable
internal fun StudioFilterEditor(
    state: StudioState, initial: PixelFilterPlan,
    request: (PixelFilterPreview) -> Unit, apply: (PixelFilterPlan) -> Unit, dismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filter = LayerAdjustment.decode(initial.value) ?: return
    var values by remember(initial) { mutableStateOf(filter.values(initial.value)) }
    var original by remember { mutableStateOf(false) }
    var selected by remember(filter) { mutableIntStateOf(0) }
    // A numeric chip edits its own row without changing the canvas drag target.
    var editingIndex by remember(filter) { mutableStateOf<Int?>(null) }
    val title = stringResource(filter.title)
    var mapping by remember(initial) { mutableStateOf(initial.mapping) }
    // A reset or the final slider event may arrive in the same frame as confirmation.
    fun currentPlan() = PixelFilterPlan(filter.encode(values), mapping)
    val edit = currentPlan()
    val send by rememberUpdatedState(request)
    val held = remember(initial, state.shortcuts) { mutableStateMapOf<Key, Command>() }
    val comparing = original || Command.FilterCompare in held.values
    LaunchedEffect(edit, comparing) { send(PixelFilterPreview(edit, comparing)) }

    fun reset() {
        values = filter.defaults
        mapping = LayerMapping.defaultFor(filter)
        // A held comparison ends on release, even when a shortcut resets the draft.
    }

    val labels = filter.fields.map { stringResource(it) }
    val range = filter.ranges.getOrNull(selected) ?: 0..1
    fun update(index: Int, value: Int) {
        values = filter.change(values, index, value)
        original = false
    }
    val colors = RevoTheme.colors
    val span = range.last - range.first
    val label = labels.getOrNull(selected)
    val display = label?.let { filter.label(selected, values[selected]) }
    val single = labels.size == 1 && values.size == 1
    val dock = RevoSmoothCornerShape(RevoTheme.corners.panel)
    val opacity = state.appearance.panels.floatingOpacity
    val surface = toolPanelGlass(LocalToolGlass.current, opacity)
        ?: Modifier.background(colors.panelHi.copy(alpha = opacity))
    val style = state.style
    val bottom = remember(style) { style.floating.toolPanelBottomDp(style.mode == WorkspaceMode.FLOATING) }
    val focus = remember { FocusRequester() }
    val acceptsKeys = LocalWindowInfo.current.isWindowFocused && editingIndex == null && !state.editingText
    LaunchedEffect(acceptsKeys) {
        if (acceptsKeys) focus.requestFocus() else {
            held.clear()
            original = false
        }
    }
    Box(
        modifier.fillMaxSize().clipToBounds()
            .onPreviewKeyEvent { event ->
                // Match releases by physical key even when the modifier was released first.
                if (event.type == KeyEventType.KeyUp) return@onPreviewKeyEvent held.remove(event.key) != null
                if (!acceptsKeys || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (event.key == Key.Escape) {
                    dismiss()
                    return@onPreviewKeyEvent true
                }
                if (event.key in held) return@onPreviewKeyEvent true
                val action = event.studioChord()?.let(state.shortcuts::owner) as? Command
                    ?: return@onPreviewKeyEvent false
                if (action != Command.FilterCompare && action != Command.FilterReset) return@onPreviewKeyEvent false
                held[event.key] = action
                if (action == Command.FilterReset) reset()
                true
            }
            .focusRequester(focus).focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.matchParentSize().filterPreviewGesture(
                initial, selected, acceptsKeys, range,
                viewport = state.viewport, gestures = state.appearance.gestures,
                value = { if (label == null) null else values[selected] },
                compare = { original = it }, update = { update(selected, it) },
            ),
        )
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 18.dp).padding(horizontal = 12.dp)
                .clip(CircleShape).blockPainting().then(surface)
                .glassBorder(CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
        ) {
            PaintingFilterTopBar(
                if (label == null) title else "$title · $label", display,
                ((values.getOrNull(selected) ?: 0) - range.first).toFloat() / span, comparing, { original = it },
                onSlide = { update(selected, range.first + (it * span).roundToInt()) },
                onEdit = { editingIndex = selected },
            )
        }
        Box(
            Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, top = 66.dp, bottom = bottom.dp)
                .clip(dock).blockPainting().then(surface).glassBorder(dock).padding(10.dp),
        ) {
            PaintingFilterDock(
                filter.id, label?.let { "$it · $display" },
                onReset = ::reset,
                onCancel = dismiss,
                onApply = { if (!state.busy) apply(currentPlan()) },
                editSingle = if (single) ({ editingIndex = 0 }) else null,
                controls = if (single) null else ({
                    mapping?.let { controls ->
                        LayerMappingControls(controls, state) {
                            mapping = it
                            original = false
                        }
                    }
                    for (i in labels.indices) {
                        PaintingFilterParameter(
                            labels[i], filter.label(i, values[i]), i == selected, onSelect = { selected = i },
                            onEditValue = { editingIndex = i },
                        )
                    }
                    if (filter == ColorToAlpha) {
                        PaintingKeyColor(keyingColors[values.last()]) {
                            values = filter.change(values, values.lastIndex, keyingColors.indexOf(it))
                            original = false
                        }
                    }
                    if (filter == Edges || filter == Emboss || filter == EdgeGlow) {
                        PaintingFilterMode(filter.id, values.last()) {
                            values = filter.change(values, values.lastIndex, it)
                            original = false
                        }
                    }
                    if (filter == Luminosity || filter == Lineart) {
                        PaintingFilterAlphaOption(filter.id, values.last() == 1) { checked ->
                            values = filter.change(values, values.lastIndex, if (checked) 1 else 0)
                            original = false
                        }
                    }
                }),
            )
        }
    }
    editingIndex?.let { index ->
        DisposableEffect(state) {
            state.editingText = true
            onDispose { state.editingText = false }
        }
        val scale = filter.stepsPerUnit(index)
        val bounds = filter.ranges[index]
        PaintingSliderDialog(
            labels[index], values[index].toDouble() / scale, bounds.first.toFloat() / scale..bounds.last.toFloat() / scale,
            filter.unit(index), { editingIndex = null },
        ) { update(index, (it * scale).roundToInt()) }
    }
}

@Composable
private fun LayerMappingControls(
    mapping: LayerMapping, state: StudioState, update: (LayerMapping) -> Unit,
) {
    when (mapping) {
        is LayerMapping.Curves -> {
            val points = remember(mapping) {
                mapping.channels.map { channel -> channel.map { Offset(it.x, it.y) } }
            }
            PaintingLayerCurves(points) { next ->
                val channels = next.map { channel -> channel.map { Point2D(it.x, it.y) } }
                // Reject coincident or out-of-range points while the pointer moves across handles.
                val valid = try {
                    LayerMapping.Curves(channels)
                } catch (_: IllegalArgumentException) {
                    return@PaintingLayerCurves
                }
                update(valid)
            }
        }
        is LayerMapping.Gradient -> StudioGradientMapEditor(
            state, mapping.stops, mapping.reverse,
        ) { stops, reverse ->
            update(LayerMapping.Gradient(stops, reverse))
        }
    }
}
