// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.MixingCommand.*
import com.reverie.paint.studio.StudioMixingState.Companion.HEIGHT
import com.reverie.paint.studio.StudioMixingState.Companion.WIDTH
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

/** Scratch palette with its own native undo stack. It stays available across document changes. */
@Composable
fun StudioMixing(state: StudioState) {
    val pad = state.mixing
    val enabled = pad.dispatch != null && !state.busy
    DisposableEffect(pad, pad.dispatch) {
        // A previous host can have detached while a pen was down. Discard only the uncommitted coat.
        pad.send(Cancel)
        onDispose { pad.invalidatePick() }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = minOf(
            (maxWidth - 12.dp).coerceAtLeast(1.dp),
            (maxHeight - 130.dp).coerceAtLeast(100.dp) * WIDTH / HEIGHT,
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MixingTools(state, enabled)
            RevoSegmentedBar(
                listOf(stringResource(Res.string.mixing_normal), stringResource(Res.string.mixing_pigment)),
                if (pad.pigment) 1 else 0, { pad.pigment = it == 1 },
            )
            MixingArea(state, enabled, Modifier.width(width).aspectRatio(WIDTH.toFloat() / HEIGHT))
            val label = stringResource(Res.string.mixing_radius)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = RevoTheme.colors.subText, fontSize = 12.sp)
                RevoSlider(
                    pad.radius, { pad.radius = it },
                    Modifier.weight(1f).height(32.dp).padding(horizontal = 8.dp)
                        .semantics { contentDescription = label },
                    valueRange = 3f..56f, enabled = enabled,
                )
                Text("${pad.radius.roundToInt()} px", color = RevoTheme.colors.text, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MixingTools(state: StudioState, enabled: Boolean) {
    val pad = state.mixing
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        QuickEditor(
            state, DockItem.COLOR, Icons.Rounded.Palette, stringResource(Res.string.quick_open_color),
            swatch = state.color,
        ) { StudioColorPanel(state) }
        ActionIcon(StudioTool.Brush.icon, stringResource(Res.string.tool_brush), enabled, pad.tool == Paint) {
            pad.choose(Paint)
        }
        ActionIcon(Icons.Rounded.TouchApp, stringResource(Res.string.mixing_smudge), enabled, pad.tool == Blend) {
            pad.choose(Blend)
        }
        ActionIcon(StudioTool.Picker.icon, stringResource(Res.string.tool_picker), enabled, pad.tool == Pick) {
            pad.choose(Pick)
        }
        Spacer(Modifier.width(6.dp))
        ActionIcon(
            Icons.AutoMirrored.Rounded.Undo, stringResource(Res.string.mixing_undo), enabled && pad.flags and 1 != 0,
        ) {
            pad.send(Undo)
        }
        ActionIcon(
            Icons.AutoMirrored.Rounded.Redo, stringResource(Res.string.mixing_redo), enabled && pad.flags and 2 != 0,
        ) {
            pad.send(Redo)
        }
        ActionIcon(Icons.Rounded.DeleteOutline, stringResource(Res.string.mixing_clear), enabled) { pad.send(Clear) }
    }
}

@Composable
private fun MixingArea(state: StudioState, enabled: Boolean, modifier: Modifier) {
    val pad = state.mixing
    val shape = RevoSmoothCornerShape(RevoTheme.corners.md)
    val label = stringResource(Res.string.mixing_area)
    val active = enabled && LocalWindowInfo.current.isWindowFocused
    val loupe = remember { Path() }
    var cursorX by remember { mutableFloatStateOf(Float.NaN) }
    var cursorY by remember { mutableFloatStateOf(Float.NaN) }
    var sampling by remember { mutableStateOf(false) }
    DisposableEffect(pad, active) { onDispose { pad.invalidatePick() } }
    Canvas(
        // White paper is part of the palette even with a dark interface. Untouched areas pick no paint.
        modifier.clip(shape).background(Color.White).border(1.dp, RevoTheme.colors.border, shape)
            .semantics { contentDescription = label; if (!enabled) disabled() }
            .pointerHoverIcon(PointerIcon.Crosshair)
            .pointerInput(pad, pad.tool, active) {
                if (!active) return@pointerInput
                awaitEachGesture {
                    var event = awaitPointerEvent()
                    while (event.type != PointerEventType.Press) event = awaitPointerEvent()
                    val down = event.changes.firstOrNull { it.changedToDown() } ?: return@awaitEachGesture
                    if (size.width <= 0 || size.height <= 0 || !down.position.isFinite) return@awaitEachGesture
                    val scaleX = WIDTH.toFloat() / size.width
                    val scaleY = HEIGHT.toFloat() / size.height
                    val picking = pad.tool == Pick || event.buttons.isSecondaryPressed ||
                        event.keyboardModifiers.isAltPressed
                    val ink = state.color
                    pad.invalidatePick()
                    sampling = picking
                    var point = down
                    var finished = false
                    try {
                        while (!point.isConsumed && point.position.isFinite) {
                            point.consume()
                            cursorX = point.position.x
                            cursorY = point.position.y
                            val x = cursorX * scaleX
                            val y = cursorY * scaleY
                            if (!point.pressed) {
                                if (picking) pad.send(Pick, x, y) { color ->
                                    if (!state.busy && state.color == ink) state.selectColor(color)
                                } else pad.send(Finish, x, y)
                                finished = true
                                break
                            }
                            if (!picking) {
                                if (point === down) pad.send(pad.tool, x, y, ink.toArgb()) else pad.send(Move, x, y)
                            }
                            point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        }
                    } finally {
                        if (!finished && !picking) pad.send(Cancel)
                        cursorX = Float.NaN
                        sampling = false
                    }
                }
            },
    ) {
        val bitmap = pad.image
        val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (bitmap != null) drawImage(bitmap, dstSize = target)
        if (!cursorX.isFinite()) return@Canvas
        val cursor = Offset(cursorX, cursorY)
        val radius = if (sampling) 4.dp.toPx() else pad.radius * size.width / WIDTH
        drawCircle(Color.Black, radius, cursor, style = Stroke(2.dp.toPx()))
        drawCircle(Color.White, radius, cursor, style = Stroke(1.dp.toPx()))
        if (sampling && bitmap != null) {
            val r = 23.dp.toPx().coerceAtMost(size.minDimension / 4f)
            val x = cursorX.coerceIn(r, size.width - r)
            val y = if (cursorY > r * 2.5f) cursorY - r * 1.5f else cursorY + r * 1.5f
            val center = Offset(x, y.coerceIn(r, size.height - r))
            loupe.reset()
            loupe.addOval(Rect(center, r))
            clipPath(loupe) {
                drawCircle(Color.White, r, center)
                withTransform({
                    translate(center.x - cursor.x, center.y - cursor.y)
                    scale(3f, 3f, cursor)
                }) { drawImage(bitmap, dstSize = target) }
            }
            drawCircle(Color.Black, r, center, style = Stroke(1.dp.toPx()))
            drawCircle(Color.White, 3.dp.toPx(), center, style = Stroke(1.dp.toPx()))
        }
    }
}
