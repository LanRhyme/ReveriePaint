// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.StudioTone.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private fun StudioState.adjustments() = listOf<Pair<StringResource, Adjustment>>(
    Res.string.tones_curves to Curves(),
    Res.string.tones_map to GradientMap(gradient.effectiveStops(this), gradient.reverse),
    Res.string.tones_levels to Levels(),
    Res.string.tones_exposure to Exposure(),
    Res.string.tones_posterize to Posterize(),
    Res.string.tones_threshold to Threshold(),
    Res.string.tones_balance to Balance(),
    Res.string.tones_temperature to Temperature(),
)

/** The host exclusively owns preview rendering and the final edit. Each mode retains its local draft. */
@Composable
fun StudioToneDialog(
    state: StudioState,
    preview: ImageBitmap?,
    requestPreview: (StudioTone) -> Unit,
    apply: (StudioTone) -> Unit,
    dismiss: () -> Unit,
) {
    val defaults = remember(state) { state.adjustments() }
    val drafts = remember(state) { defaults.map { it.second }.toMutableStateList() }
    var mode by remember(state) { mutableIntStateOf(0) }
    var original by remember(state) { mutableStateOf(false) }
    var opacity by remember(state) { mutableIntStateOf(255) }
    val tone = StudioTone(drafts[mode], opacity)
    val shown = if (original) StudioTone() else tone
    val request by rememberUpdatedState(requestPreview)
    LaunchedEffect(state, original, shown) { request(shown) }
    DisposableEffect(state) {
        state.editingText = true
        onDispose { state.editingText = false }
    }

    @Composable
    fun Controls() {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RevoSelect(
                defaults.map { stringResource(it.first) }, mode,
                { mode = it; original = false }, Modifier.weight(1f),
            )
            ActionIcon(Icons.Rounded.Restore, stringResource(Res.string.tones_reset)) {
                drafts[mode] = defaults[mode].second
                opacity = 255
                original = false
            }
        }
        ToneFields(tone.adjustment) {
            drafts[mode] = it
            original = false
        }
        RevoDivider()
        val percent = (opacity * 100f / 255).roundToInt()
        ToneSlider(Res.string.opacity, opacity.toFloat(), 0f..255f, display = "$percent%") {
            opacity = it.roundToInt()
            original = false
        }
    }

    ToneEditorDialog(
        state, stringResource(Res.string.tones_title), preview, original, { original = it }, { apply(tone) }, dismiss,
    ) { Controls() }
}

@Composable
internal fun ToneEditorDialog(
    state: StudioState, title: String, preview: ImageBitmap?, original: Boolean, compare: (Boolean) -> Unit,
    apply: () -> Unit, dismiss: () -> Unit, controls: @Composable () -> Unit,
) {
    RevoDialogSurface(dismiss, maxWidth = 846.dp) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionIcon(Icons.Rounded.Close, stringResource(Res.string.cancel), onClick = dismiss)
            Text(
                title, Modifier.weight(1f), color = RevoTheme.colors.text,
                fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            RevoTextButton(apply, primary = true, enabled = !state.busy) {
                Text(stringResource(Res.string.tones_apply))
            }
        }
        Spacer(Modifier.height(12.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            val spacing = Arrangement.spacedBy(10.dp)
            val height = maxHeight.coerceAtMost(458.dp)
            if (maxWidth >= 584.dp) {
                Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    TonePreview(preview, original, compare, Modifier.weight(1.08f).fillMaxHeight())
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = spacing,
                    ) { controls() }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = spacing,
                ) {
                    TonePreview(preview, original, compare, Modifier.fillMaxWidth().height(218.dp))
                    controls()
                }
            }
        }
    }
}

@Composable
private fun TonePreview(preview: ImageBitmap?, original: Boolean, compare: (Boolean) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RevoSegmentedBar(
            listOf(stringResource(Res.string.tones_original), stringResource(Res.string.tones_result)),
            if (original) 0 else 1, { compare(it == 0) },
        )
        val label = stringResource(Res.string.tones_preview)
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RevoTheme.current.smoothCardShape)
                .background(RevoTheme.colors.panelHi).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null && preview.width > 0 && preview.height > 0) {
                Image(
                    preview, null,
                    Modifier.aspectRatio(preview.width.toFloat() / preview.height).background(rememberChecker()),
                    contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium,
                )
            } else {
                RevoCircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun ToneFields(adjustment: Adjustment, update: (Adjustment) -> Unit) {
    when (val a = adjustment) {
        is Curves -> ToneCurves(a, update)
        is GradientMap -> ToneMap(a, update)
        is Levels -> {
            ToneSlider(Res.string.tones_black, a.black, 0f..254f) { update(a.copy(black = minOf(it, a.white - 1))) }
            ToneSlider(Res.string.tones_white, a.white, 1f..255f) { update(a.copy(white = maxOf(it, a.black + 1))) }
            ToneSlider(Res.string.tones_gamma, a.gamma, .1f..3f, fine = true) { update(a.copy(gamma = it)) }
        }
        is Exposure -> {
            ToneSlider(Res.string.tones_exposure, a.ev, -3f..3f, fine = true, display = "${a.ev} EV") {
                update(a.copy(ev = it))
            }
            ToneSlider(Res.string.tones_gamma, a.gamma, .2f..3f, fine = true) { update(a.copy(gamma = it)) }
        }
        is Posterize -> ToneSlider(Res.string.tones_steps, a.levels.toFloat(), 2f..32f) {
            update(Posterize(it.roundToInt()))
        }
        is Threshold -> ToneSlider(Res.string.tones_threshold, a.value.toFloat(), 1f..255f) {
            update(Threshold(it.roundToInt()))
        }
        is Balance -> {
            ToneSlider(Res.string.tones_cyan_red, a.red, -100f..100f) { update(a.copy(red = it)) }
            ToneSlider(Res.string.tones_magenta_green, a.green, -100f..100f) { update(a.copy(green = it)) }
            ToneSlider(Res.string.tones_yellow_blue, a.blue, -100f..100f) { update(a.copy(blue = it)) }
        }
        is Temperature -> {
            ToneSlider(Res.string.tones_warmth, a.warmth.toFloat(), -100f..100f) {
                update(a.copy(warmth = it.roundToInt()))
            }
            ToneSlider(Res.string.tones_tint, a.tint.toFloat(), -100f..100f) {
                update(a.copy(tint = it.roundToInt()))
            }
        }
    }
}

@Composable
private fun ToneSlider(
    resource: StringResource,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    fine: Boolean = false,
    display: String = if (fine) value.toString() else value.roundToInt().toString(),
    update: (Float) -> Unit,
) {
    val label = stringResource(resource)
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 13.sp)
            Text(display, color = RevoTheme.colors.subText, fontSize = 13.sp)
        }
        val steps = if (fine) 100f else 1f
        RevoSlider(
            value, { update((it * steps).roundToInt() / steps) },
            Modifier.semantics { contentDescription = label }, valueRange = range,
        )
    }
}

@Composable
private fun ToneMap(map: GradientMap, update: (Adjustment) -> Unit) {
    val ramp = remember(map.stops) {
        Brush.horizontalGradient(*map.stops.map { it.position to Color(it.colorArgb) }.toTypedArray())
    }
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(RevoTheme.current.smoothCardShape)
            .background(rememberChecker()).graphicsLayer { scaleX = if (map.reverse) -1f else 1f }.background(ramp),
    )
    val label = stringResource(Res.string.gradients_reverse)
    Row(verticalAlignment = Alignment.CenterVertically) {
        RevoCheckbox(map.reverse, { update(map.copy(reverse = it)) }, Modifier.semantics { contentDescription = label })
        Text(label, color = RevoTheme.colors.text, fontSize = 13.sp)
    }
    Text(stringResource(Res.string.tones_map_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
}

@Composable
private fun ToneCurves(curves: Curves, update: (Adjustment) -> Unit) {
    var channel by remember { mutableIntStateOf(0) }
    val labels = listOf(
        stringResource(Res.string.tones_rgb), stringResource(Res.string.tones_red),
        stringResource(Res.string.tones_green), stringResource(Res.string.tones_blue),
    )
    RevoSegmentedBar(labels, channel, { channel = it })
    key(channel) {
        val points = curves.channels[channel]
        var selected by remember { mutableIntStateOf(-1) }
        fun replace(next: List<Offset>) {
            update(curves.copy(channels = curves.channels.toMutableList().also { it[channel] = next }))
        }
        val colors = RevoTheme.colors
        // Match the RGB plot colors in Android's layer curve editor.
        val inks = listOf(colors.accent, Color(0xFFFF5252), Color(0xFF4CAF50), Color(0xFF448AFF))
        val refs = mutableListOf<RevoCurveReference>()
        for (i in 0..3) {
            if (i == channel) continue
            val spline = remember(curves.channels[i]) { SteffenSpline(curves.channels[i]) }
            val ink = inks[i].copy(alpha = if (i == 0) .25f else .35f)
            refs += RevoCurveReference(ink) { spline.evaluate(it * 255f) / 255f }
        }
        val spline = remember(points) { SteffenSpline(points) }
        val title = labels[channel]
        RevoCurveEditor(
            points = remember(points) { points.map { it / 255f } },
            onPointsChange = { next -> replace(next.map { it * 255f }) },
            modifier = Modifier.fillMaxWidth().height(212.dp).clip(RevoTheme.current.smoothCardShape)
                .background(colors.panelHi).semantics { contentDescription = title },
            style = RevoCurveStyle.Tone, color = inks[channel],
            selectedIndex = selected, onSelectionChange = { selected = it },
            evaluate = { spline.evaluate(it * 255f) / 255f }, references = refs,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val point = points.getOrNull(selected)
            val text = if (point == null) stringResource(Res.string.tones_curve_hint)
            else stringResource(Res.string.tones_point, point.x.roundToInt(), point.y.roundToInt())
            Text(text, Modifier.weight(1f), color = colors.subText, fontSize = 12.sp)
            ActionIcon(
                Icons.Rounded.DeleteOutline, stringResource(Res.string.tones_remove),
                enabled = selected in 1 until points.lastIndex,
            ) {
                replace(points.filterIndexed { i, _ -> i != selected })
                selected = -1
            }
            ActionIcon(Icons.Rounded.Refresh, stringResource(Res.string.tones_reset_channel)) {
                replace(identityCurve)
                selected = -1
            }
        }
    }
}
