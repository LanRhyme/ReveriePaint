// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAdjustment.*
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.Point2D
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoCircularProgressIndicator
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import kotlin.math.roundToInt
import kotlin.time.TimeSource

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

private fun LayerAdjustment.number(index: Int, value: Int): String = when (stepsPerUnit(index)) {
    1 -> value.toString()
    50 -> "${value / 50}.${((value % 50) * 2).toString().padStart(2, '0')}"
    else -> (value.toDouble() / stepsPerUnit(index)).toString()
}

private fun LayerAdjustment.label(index: Int, value: Int): String {
    val sign = if (ranges[index].first < 0 && value >= 0) "+" else ""
    val unit = when (this) {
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
    return sign + number(index, value) + unit
}

@Composable
fun StudioLayerFilterDialog(
    state: StudioState, index: Int, preview: ImageBitmap?,
    request: (LayerFilterPreview) -> Unit, apply: (LayerEdit.Node) -> Unit, dismiss: () -> Unit,
) {
    val node = state.document.layers.getOrNull(index)?.node ?: return
    if (!node.adjustment) return
    fun PixelFilterPlan.layerEdit() = LayerEdit.Node(index, NodeAction.SetAdjustment, value, mapping = mapping)
    StudioFilterEditor(
        state, PixelFilterPlan(node.argument, node.mapping), preview,
        request = { request(LayerFilterPreview(it.filter.layerEdit(), it.original)) },
        apply = { apply(it.layerEdit()) }, dismiss = dismiss,
    )
}

@Composable
internal fun StudioFilterEditor(
    state: StudioState, initial: PixelFilterPlan, preview: ImageBitmap?,
    request: (PixelFilterPreview) -> Unit, apply: (PixelFilterPlan) -> Unit, dismiss: () -> Unit,
) {
    val filter = LayerAdjustment.decode(initial.value) ?: return
    var values by remember(initial) { mutableStateOf(filter.values(initial.value)) }
    var original by remember { mutableStateOf(false) }
    var selected by remember(filter) { mutableIntStateOf(0) }
    var input by remember(filter) { mutableStateOf(false) }
    val title = stringResource(filter.title)
    var mapping by remember(initial) { mutableStateOf(initial.mapping) }
    val edit = PixelFilterPlan(filter.encode(values), mapping)
    val send by rememberUpdatedState(request)
    val held = remember(initial, state.shortcuts) { mutableStateMapOf<Key, Command>() }
    val comparing = original || Command.FilterCompare in held.values
    LaunchedEffect(edit, comparing) { send(PixelFilterPreview(edit, comparing)) }

    fun reset() {
        values = filter.defaults
        mapping = LayerMapping.defaultFor(filter)
        original = false
    }

    val labels = filter.fields.map { stringResource(it) }
    val range = filter.ranges.getOrNull(selected) ?: 0..1
    fun update(value: Int) {
        values = filter.change(values, selected, value)
        original = false
    }
    val colors = RevoTheme.colors
    val span = range.last - range.first
    val label = labels.getOrNull(selected)
    val display = label?.let { filter.label(selected, values[selected]) }
    val single = labels.size == 1 && values.size == 1
    val dock = RevoSmoothCornerShape(RevoTheme.corners.panel)
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = remember { FocusRequester() }
        val acceptsKeys = LocalWindowInfo.current.isWindowFocused && !input && !state.editingText
        LaunchedEffect(acceptsKeys) {
            if (acceptsKeys) focus.requestFocus() else held.clear()
        }
        Box(
            Modifier.fillMaxSize().studioCanvasBackdrop(state).padding(horizontal = 12.dp, vertical = 18.dp)
                .onPreviewKeyEvent { event ->
                    // Match releases by physical key even when the modifier was released first.
                    if (event.type == KeyEventType.KeyUp) return@onPreviewKeyEvent held.remove(event.key) != null
                    if (!acceptsKeys || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (event.key in held) return@onPreviewKeyEvent true
                    val action = event.studioChord()?.let(state.shortcuts::owner) as? Command ?: return@onPreviewKeyEvent false
                    if (action != Command.FilterCompare && action != Command.FilterReset) return@onPreviewKeyEvent false
                    held[event.key] = action
                    if (action == Command.FilterReset) reset()
                    true
                }
                .focusRequester(focus).focusable(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize().padding(vertical = 42.dp).filterPreviewGesture(
                    initial, selected, LocalWindowInfo.current.isWindowFocused,
                    range, value = { if (label == null) null else values[selected] },
                    compare = { original = it }, update = ::update,
                ),
                contentAlignment = Alignment.Center,
            ) {
                if (preview != null && preview.width > 0 && preview.height > 0) {
                    Image(
                        preview, stringResource(Res.string.tones_preview),
                        Modifier.aspectRatio(preview.width.toFloat() / preview.height).background(rememberChecker()),
                        contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium,
                    )
                } else {
                    RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
            Box(
                Modifier.align(Alignment.TopCenter).clip(CircleShape).background(colors.panelHi)
                    .glassBorder(CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                PaintingFilterTopBar(
                    if (label == null) title else "$title · $label", display,
                    ((values.getOrNull(selected) ?: 0) - range.first).toFloat() / span, comparing, { original = it },
                    onSlide = { update(range.first + (it * span).roundToInt()) },
                    onEdit = { input = true },
                )
            }
            Box(
                Modifier.align(Alignment.BottomCenter).padding(top = 48.dp)
                    .clip(dock).background(colors.panelHi).glassBorder(dock).padding(10.dp),
            ) {
                PaintingFilterDock(
                    filter.id, label?.let { "$it · $display" },
                    onReset = ::reset,
                    onCancel = dismiss,
                    onApply = { if (!state.busy) apply(edit) },
                    editSingle = if (single) ({ input = true }) else null,
                    controls = if (single) null else ({
                        mapping?.let { controls ->
                            LayerMappingControls(controls, state.gradientSwatches) {
                                mapping = it
                                original = false
                            }
                        }
                        for (i in labels.indices) {
                            PaintingFilterParameter(
                                labels[i], filter.label(i, values[i]), i == selected, onSelect = { selected = i },
                                onEditValue = { selected = i; input = true },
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
    }
    if (input && label != null) {
        val low = filter.number(selected, range.first)
        val high = filter.number(selected, range.last)
        val scale = filter.stepsPerUnit(selected)
        fun parse(text: String): Int? {
            val steps = (text.toDoubleOrNull() ?: return null) * scale
            return if (steps in range.first.toDouble()..range.last.toDouble()) steps.roundToInt() else null
        }
        NameDialog(
            state, "${labels[selected]} ($low–$high)", filter.number(selected, values[selected]),
            { input = false }, { parse(it) != null },
        ) {
            update(checkNotNull(parse(it)))
            input = false
        }
    }
}

/** CanvasTouchViewTouchDispatch uses the whole preview for both comparison and parameter drags. */
internal fun Modifier.filterPreviewGesture(
    initial: PixelFilterPlan, selected: Int, focused: Boolean, range: IntRange,
    value: () -> Int?, compare: (Boolean) -> Unit, update: (Int) -> Unit,
): Modifier = pointerInput(initial, selected, focused) {
    if (!focused) return@pointerInput
    val slop = 8.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val mouse = down.type == PointerType.Mouse
        if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        down.consume()
        val start = TimeSource.Monotonic.markNow()
        var comparing = false
        var dragging = false
        var lastX = down.position.x
        var amount = value()?.toFloat()
        try {
            while (true) {
                val event = if (dragging || comparing) awaitPointerEvent()
                else withTimeoutOrNull(300L - start.elapsedNow().inWholeMilliseconds) { awaitPointerEvent() }
                if (event == null) {
                    comparing = true
                    compare(true)
                    continue
                }
                val change = event.changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed || !change.pressed) break
                if (mouse && !event.buttons.isPrimaryPressed) break
                if (!dragging && (change.position - down.position).getDistanceSquared() <= slop * slop) continue
                dragging = true
                if (comparing) {
                    comparing = false
                    compare(false)
                }
                // Curves, gradient maps and toggle-only effects can compare but have no slider.
                val current = amount ?: break
                change.consume()
                val delta = (change.position.x - lastX) / size.width.coerceAtLeast(200)
                lastX = change.position.x
                // Keep fractional movement, clamping each step so reversing at an endpoint works immediately.
                amount = (current + delta * (range.last - range.first))
                    .coerceIn(range.first.toFloat(), range.last.toFloat())
                update(amount.roundToInt())
            }
        } finally {
            if (comparing) compare(false)
        }
    }
}

@Composable
private fun LayerMappingControls(
    mapping: LayerMapping, swatches: StudioGradientSwatches, update: (LayerMapping) -> Unit,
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
        is LayerMapping.Gradient -> StudioGradientMapEditor(swatches, mapping.stops, mapping.reverse) { stops, reverse ->
            update(LayerMapping.Gradient(stops, reverse))
        }
    }
}
