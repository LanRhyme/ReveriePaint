// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.OklchColor
import com.reverie.paint.model.OklchColor.Companion.MAX_CHROMA
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.*

private fun OklchColor.relativeChroma(): Float {
    val limit = OklchColor.findMaxChromaInGamut(l, h)
    return if (limit > 0f) (c / limit).coerceIn(0f, 1f) else 0f
}

/**
 * Keep the requested coordinates separate from the brush's quantized sRGB value. A drag updates
 * the comparison baseline once on release and never overwrites the secondary color.
 */
internal class OklchEditor(val state: StudioState) {
    private data class Start(val ink: Color, val sample: OklchColor, val ratio: Float)

    private var start: Start? = null
    private var ink = state.color
    var sample by mutableStateOf(OklchColor.fromRgbInt(ink.toArgb()))
        private set
    var ratio by mutableFloatStateOf(sample.relativeChroma())
        private set

    fun sync() {
        if (ink == state.color) return
        start = null
        ink = state.color
        val next = OklchColor.fromRgbInt(ink.toArgb())
        sample = if (next.c < .005f) next.copy(h = sample.h) else next
        ratio = sample.relativeChroma()
    }

    fun swap() {
        if (state.busy) return
        start = null
        state.swapColors()
        ink = state.color
        // Unlike an external update, an explicit swap replaces even a gray or clipped sample.
        sample = OklchColor.fromRgbInt(ink.toArgb())
        ratio = sample.relativeChroma()
    }

    fun preview(next: OklchColor, relative: Float = next.relativeChroma()) {
        if (state.busy || next.l !in 0f..1f || next.c !in 0f..MAX_CHROMA || next.h !in 0f..360f) return
        sync()
        if (start == null) start = Start(ink, sample, ratio)
        sample = next
        ratio = relative
        ink = Color(next.toRgbInt())
        state.color = ink
    }

    fun finish(cancelled: Boolean = false) {
        sync()
        val origin = start ?: return
        start = null
        if (cancelled || state.busy) {
            ink = origin.ink
            state.color = ink
            sample = origin.sample
            ratio = origin.ratio
        } else if (origin.ink != ink) {
            state.previousColor = origin.ink
        }
    }

    fun slice(x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        val l = 1f - y.coerceIn(0f, 1f)
        preview(OklchColor.clipToGamut(l, x.coerceIn(0f, 1f) * MAX_CHROMA, sample.h))
    }

    fun wheel(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        val distance = hypot(dx, dy).coerceAtMost(1f)
        val h = if (distance == 0f) sample.h else (atan2(dy, dx) * 180f / PI.toFloat() + 360f) % 360f
        val max = OklchColor.findMaxChromaInGamut(sample.l, h)
        preview(OklchColor(sample.l, distance * max, h), distance)
    }

    fun wheelLightness(l: Float) {
        val max = OklchColor.findMaxChromaInGamut(l, sample.h)
        preview(OklchColor(l, ratio * max, sample.h), ratio)
    }
}

private enum class Picker { Slice, Wheel, Sliders }

@Composable
fun StudioOklch(state: StudioState) {
    val editor = remember(state) { OklchEditor(state) }
    LaunchedEffect(state.color) { editor.sync() }
    var picker by remember { mutableStateOf(Picker.Slice) }
    val haptic = LocalHapticFeedback.current
    val colors = RevoTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fieldHeight = (maxHeight - 184.dp).coerceIn(100.dp, 320.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 9.dp, end = 9.dp, top = 5.dp, bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = stringResource(Res.string.quick_open_color)
                QuickEditor(state, DockItem.COLOR, title, trigger = { open ->
                    Text(
                        stringResource(Res.string.quick_oklch_window_title),
                        Modifier.weight(1f).semantics { contentDescription = title }.clickable(onClick = open),
                        color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    )
                }) { StudioColorPanel(state) }
                PaintingOklchSwap(
                    state.color, state.secondaryColor, stringResource(Res.string.palette_swap),
                    enabled = !state.busy, onSwap = editor::swap,
                )
            }
            Spacer(Modifier.height(4.dp))
            val labels = listOf(
                stringResource(Res.string.oklch_slice),
                stringResource(Res.string.oklch_wheel),
                stringResource(Res.string.oklch_sliders),
            )
            RevoSegmentedBar(
                labels.size, picker.ordinal,
                onSelect = {
                    picker = Picker.entries[it]
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                modifier = Modifier.fillMaxWidth().height(26.dp),
                trackColor = colors.panelHi.copy(alpha = .4f), pillColor = colors.accent.copy(alpha = .22f),
                trackCornerRadius = RevoTheme.corners.sm, pillCornerRadius = RevoTheme.corners.xs, trackPadding = 2.dp,
            ) { index, active ->
                Text(
                    labels[index], fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) colors.accent else colors.subText, maxLines = 1,
                )
            }
            Spacer(Modifier.height(7.dp))
            when (picker) {
                Picker.Slice -> {
                    ColorField(editor, wheel = false, Modifier.fillMaxWidth().height(fieldHeight))
                    ChannelSlider(editor, Channel.Hue)
                }
                Picker.Wheel -> {
                    ColorField(editor, wheel = true, Modifier.size(fieldHeight))
                    ChannelSlider(editor, Channel.Lightness, relative = true)
                }
                Picker.Sliders -> Channel.entries.forEach { ChannelSlider(editor, it) }
            }
            Spacer(Modifier.height(7.dp))
            OklchHex(editor.sample)
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun OklchHex(sample: OklchColor) {
    val colors = RevoTheme.colors
    val clipboard = LocalClipboardManager.current
    val hex = sample.toHex()
    val inGamut = sample.isInGamut()
    var copied by remember(hex) { mutableStateOf(false) }
    if (copied) LaunchedEffect(hex) {
        kotlinx.coroutines.delay(1200)
        copied = false
    }
    Row(
        Modifier.fillMaxWidth().clip(RevoTheme.corners.smoothShape(6.dp))
            .background(colors.panelHi.copy(alpha = .45f))
            .clickable(onClickLabel = stringResource(Res.string.common_copy)) {
                copied = runCatching { clipboard.setText(AnnotatedString(hex)) }.isSuccess
            }.padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(hex, color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        if (copied) Text("✓", color = colors.accent, fontSize = 11.sp)
        Text(
            if (inGamut) "sRGB OK" else stringResource(Res.string.oklch_clipped),
            color = if (inGamut) colors.subText else colors.accent,
            fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ColorField(editor: OklchEditor, wheel: Boolean, modifier: Modifier) {
    val enabled = !editor.state.busy && LocalWindowInfo.current.isWindowFocused
    val label = stringResource(if (wheel) Res.string.oklch_wheel_description else Res.string.oklch_slice_description)
    val sample = editor.sample
    Box(
        modifier.semantics { contentDescription = label }.pointerInput(editor, enabled, wheel) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                val radius = minOf(size.width, size.height) / 2f - 8.dp.toPx()
                if (size.width <= 0 || size.height <= 0 || wheel && radius <= 0f) return@awaitEachGesture
                var point = down
                var cancelled = true
                try {
                    while (!point.isConsumed) {
                        val p = point.position
                        if (!p.x.isFinite() || !p.y.isFinite()) break
                        if (wheel) editor.wheel((p.x - size.width / 2f) / radius, (p.y - size.height / 2f) / radius)
                        else editor.slice(p.x / size.width, p.y / size.height)
                        point.consume()
                        if (!point.pressed) {
                            cancelled = false
                            break
                        }
                        point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    }
                } finally {
                    editor.finish(cancelled)
                }
            }
        },
    ) {
        if (wheel) WheelBackground(sample.l) else SliceBackground(sample.h)
        Canvas(Modifier.matchParentSize()) {
            val cursor = if (wheel) {
                val angle = sample.h * PI.toFloat() / 180f
                val distance = editor.ratio * (size.minDimension / 2f - 8.dp.toPx()).coerceAtLeast(0f)
                center + Offset(cos(angle), sin(angle)) * distance
            } else {
                Offset(sample.c / MAX_CHROMA * size.width, (1f - sample.l) * size.height)
            }
            drawCircle(Color.Black.copy(.7f), 6.dp.toPx(), cursor, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 6.dp.toPx(), cursor, style = Stroke(1.5.dp.toPx()))
            drawCircle(Color(sample.toRgbInt()), 4.dp.toPx(), cursor)
        }
    }
}

/** Gradients are cached for a fixed plane. Moving its cursor never rebuilds the color field. */
@Composable
private fun BoxScope.SliceBackground(hue: Float) {
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Spacer(Modifier.matchParentSize().clip(shape).drawWithCache {
        val rows = size.height.roundToInt().coerceIn(2, 256)
        val step = size.height / rows
        val edge = FloatArray(rows)
        val strips = List(rows) { i ->
            val l = 1f - i.toFloat() / (rows - 1)
            val max = OklchColor.findMaxChromaInGamut(l, hue)
            edge[i] = size.width * max / MAX_CHROMA
            val colors = List(9) { Color(OklchColor.toRgbInt(l, max * it / 8f, hue, clip = false)) }
            Brush.horizontalGradient(colors, endX = edge[i].coerceAtLeast(1f))
        }
        onDrawBehind {
            for (i in strips.indices) {
                val y = i * step
                drawRect(strips[i], Offset(0f, y), Size(size.width, step + 1f))
                drawRect(Color.Black.copy(.25f), Offset(edge[i], y), Size(size.width - edge[i], step + 1f))
            }
        }
    })
}

@Composable
private fun BoxScope.WheelBackground(lightness: Float) {
    Spacer(Modifier.matchParentSize().drawWithCache {
        val radius = (size.minDimension / 2f - 8.dp.toPx()).coerceAtLeast(0f)
        val lut = OklchColor.computeMaxChromaLUT(lightness, 72)
        val rings = radius.roundToInt().coerceIn(2, 96)
        val step = radius / rings
        val brushes = List(rings) { i ->
            val ratio = i.toFloat() / (rings - 1)
            Brush.sweepGradient(List(lut.size + 1) { index ->
                val j = index % lut.size
                Color(OklchColor.toRgbInt(lightness, ratio * lut[j], 360f * j / lut.size, clip = false))
            })
        }
        onDrawBehind {
            if (radius > 0f) {
                val stroke = Stroke(step + 1f)
                for (i in brushes.indices) drawCircle(brushes[i], (i + .5f) * step, style = stroke)
            }
        }
    })
}

private enum class Channel(val title: StringResource, val maximum: Double, val digits: Int, val unit: String) {
    Lightness(Res.string.oklch_lightness, 100.0, 2, "%"),
    Chroma(Res.string.oklch_chroma, MAX_CHROMA.toString().toDouble(), 4, ""),
    Hue(Res.string.oklch_hue, 360.0, 2, "°");

    fun fraction(color: OklchColor) = when (this) {
        Lightness -> color.l
        Chroma -> color.c / MAX_CHROMA
        Hue -> color.h / 360f
    }

    fun change(color: OklchColor, fraction: Float) = when (this) {
        Lightness -> color.copy(l = fraction)
        Chroma -> color.copy(c = fraction * MAX_CHROMA)
        Hue -> color.copy(h = fraction * 360f)
    }

    fun decimal(fraction: Float): String {
        val raw = (fraction * maximum * 10.0.pow(digits)).roundToInt().toString().padStart(digits + 1, '0')
        return (raw.dropLast(digits) + "." + raw.takeLast(digits)).trimEnd('0').trimEnd('.')
    }
}

@Composable
private fun ChannelSlider(editor: OklchEditor, channel: Channel, relative: Boolean = false) {
    val state = editor.state
    val label = stringResource(channel.title)
    val value = channel.fraction(editor.sample)
    val text = channel.decimal(value)
    val ramp = if (channel == Channel.Hue) OklchColor(.68f, .22f, 0f) else channel.change(editor.sample, 0f)
    val gradient = remember(channel, ramp) {
        Brush.horizontalGradient(List(37) { Color(channel.change(ramp, it / 36f).toRgbInt()) })
    }
    var edit by remember(channel, state.busy) { mutableStateOf(false) }
    if (edit) DisposableEffect(state) {
        state.editingText = true
        onDispose { state.editingText = false }
    }
    fun change(fraction: Float) {
        if (relative) editor.wheelLightness(fraction) else editor.preview(channel.change(editor.sample, fraction))
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = RevoTheme.colors.subText, fontSize = 12.sp)
            Box {
                RevoTextButton({ edit = true }, enabled = !state.busy) { Text(text + channel.unit, fontSize = 12.sp) }
                RevoNumberInputPopup(
                    expanded = edit, onDismissRequest = { edit = false }, initialText = text,
                    onConfirm = {
                        change((it / channel.maximum).toFloat())
                        editor.finish()
                        edit = false
                    },
                    labels = RevoNumberInputLabels(
                        stringResource(Res.string.oklch_backspace), stringResource(Res.string.oklch_clear),
                        stringResource(Res.string.cancel), stringResource(Res.string.confirm),
                        stringResource(Res.string.oklch_left), stringResource(Res.string.oklch_right),
                    ),
                    range = 0.0..channel.maximum, decimals = channel.digits, unit = channel.unit,
                )
            }
        }
        Spacer(
            Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).background(gradient),
        )
        RevoQuickSlider(
            value, ::change, label, text + channel.unit,
            onInteractionEnd = { _, cancelled -> editor.finish(cancelled) }, tooltip = {},
            modifier = Modifier.fillMaxWidth().height(32.dp), enabled = !state.busy,
        )
    }
}
