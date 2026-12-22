// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.MixingPaletteState as Pad
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.computeEyedropperOffsetXDp
import com.reverie.paint.model.computeEyedropperOffsetYDp
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.ui.components.*
import com.reverie.paint.ui.painting.canvas.drawColorLoupe
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.painting.panels.parseColorHexOrDefault
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider

@Composable
internal fun MixingPaletteWindow(
    vm: PaintViewModel,
    haze: HazeState,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
) {
    val pad = vm.mixingPalette
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val shape = if (pad.collapsed) CircleShape else RoundedCornerShape(Theme.corners.panel)
    val slot = UiPanelSlot.MIXING_PALETTE
    val current = remember(vm.brushColor) { parseColorHexOrDefault(vm.brushColor) }
    val loupe = remember { PaletteLoupe() }
    var choosingColor by remember { mutableStateOf(false) }
    if (choosingColor) {
        CompactColorPickerPopup(
            vm = vm,
            initialHex = vm.brushColor,
            onColorConfirmed = pad::chooseColor,
            onDismiss = { choosingColor = false },
        )
    }
    val hostModifier = if (embedded) modifier else modifier.safeDrawingPadding().padding(6.dp)
    val alignment = if (embedded) Alignment.TopCenter else Alignment.TopStart
    BoxWithConstraints(hostModifier.fillMaxSize(), contentAlignment = alignment) {
        val host = IntSize(constraints.maxWidth, constraints.maxHeight)
        val limit = minOf(560f, maxWidth.value, ((maxHeight.value - 151f) * 1.5f + 20f).coerceAtLeast(260f))
        val width = if (embedded) limit else minOf(pad.widthDp, limit)
        val areaHeight = minOf((width - 20f) / 1.5f, (maxHeight.value - 151f).coerceAtLeast(54f))
        var measured by remember { mutableStateOf(IntSize.Zero) }
        var transition by remember { mutableStateOf<FloatingPillCollapseTransition?>(null) }
        fun toggle(collapsed: Boolean) {
            if (collapsed == pad.collapsed) return
            transition = FloatingPillCollapseTransition(
                originX = (host.width - measured.width).coerceAtLeast(0) * pad.xFraction,
                originY = (host.height - measured.height).coerceAtLeast(0) * pad.yFraction,
                oldW = measured.width.toFloat(),
                oldH = measured.height.toFloat(),
            )
            haptic.performHapticFeedback(
                if (collapsed) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress,
            )
            pad.collapsed = collapsed
        }
        OnFloatingPanelSettled(transition, measured) {
            transition = null
            pad.saveLayout()
        }
        val origin = remember { WindowOrigin() }
        val drag: (Offset) -> Unit = { delta ->
            val dx = (host.width - measured.width).coerceAtLeast(1)
            val dy = (host.height - measured.height).coerceAtLeast(1)
            pad.xFraction = (pad.xFraction + delta.x / dx).coerceIn(0f, 1f)
            pad.yFraction = (pad.yFraction + delta.y / dy).coerceIn(0f, 1f)
        }
        Column(
            if (embedded) Modifier else Modifier.offset {
                    IntOffset(
                        ((host.width - measured.width).coerceAtLeast(0) * pad.xFraction).roundToInt(),
                        ((host.height - measured.height).coerceAtLeast(0) * pad.yFraction).roundToInt(),
                    )
                }
                .onSizeChanged { size ->
                    val old = measured
                    if (old != IntSize.Zero) {
                        val anchor = transition
                        resolveCollapseTransitionOrigin(
                            originX = anchor?.originX ?: (host.width - old.width).coerceAtLeast(0) * pad.xFraction,
                            originY = anchor?.originY ?: (host.height - old.height).coerceAtLeast(0) * pad.yFraction,
                            oldW = anchor?.oldW ?: old.width.toFloat(),
                            oldH = anchor?.oldH ?: old.height.toFloat(),
                            newW = size.width.toFloat(), newH = size.height.toFloat(),
                            parentW = host.width.toFloat(), parentH = host.height.toFloat(),
                            edgeSnapThresholdPx = 0f,
                            mode = if (anchor != null) FloatingCollapseAnchorMode.TOP_CENTER
                                else FloatingCollapseAnchorMode.TOP_LEFT,
                            out = origin,
                        )
                        pad.xFraction = origin.x / (host.width - size.width).coerceAtLeast(1)
                        pad.yFraction = origin.y / (host.height - size.height).coerceAtLeast(1)
                    }
                    measured = size
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!embedded && !pad.collapsed) {
                ExternalFloatingPillHandle(
                    panelWidthDp = width,
                    onDragStart = { transition = null },
                    onDrag = drag,
                    onDragEnd = pad::saveLayout,
                    onClick = { toggle(true) },
                )
            }
            Box(
                if (embedded) Modifier else Modifier.reportUiSlot(vm, slot)
                    .clip(shape)
                    .evadablePanelSurface(vm, slot, shape, vm.popupPanelOpacity, haze)
                    .evadablePanelContent(vm, slot),
            ) {
                AnimatedContent(
                    targetState = !embedded && pad.collapsed,
                    transitionSpec = { floatingPanelTransition() },
                    contentAlignment = Alignment.TopCenter,
                    label = "mixingPaletteCollapse",
                ) { collapsed ->
                    if (collapsed) {
                        val label = stringResource(R.string.tool_mixing_palette)
                        Box(
                            Modifier.size(46.dp)
                                .semantics {
                                    contentDescription = label
                                    onClick {
                                        toggle(false)
                                        true
                                    }
                                }
                                .floatingGripGestures(
                                    gestureKey = "mixing_palette_ball",
                                    onDragStart = { transition = null },
                                    onDrag = drag,
                                    onDragEnd = pad::saveLayout,
                                    onClick = { toggle(false) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier.size(34.dp)
                                    .background(current, CircleShape)
                                    .border(1.5.dp, Theme.mixingPaper.copy(alpha = .5f), CircleShape),
                            )
                        }
                    } else {
                        Column(
                            Modifier.width(width.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PaletteHeader(vm, pad, drag, embedded)
                            PaletteMode(pad)
                            MixingArea(vm, pad, current, loupe, Modifier.height(areaHeight.dp).aspectRatio(1.5f))
                            PaletteTools(pad, current, limit, density.density, embedded) { choosingColor = true }
                        }
                    }
                }
            }
        }
        // Draw outside the clipped panel so the loupe can extend over the grip and screen margins.
        Canvas(Modifier.matchParentSize().onGloballyPositioned { loupe.overlay = it }) {
            val area = loupe.area ?: return@Canvas
            val overlay = loupe.overlay ?: return@Canvas
            if (!loupe.x.isFinite() || !area.isAttached || !overlay.isAttached ||
                size.minDimension < 106.dp.toPx()
            ) return@Canvas
            val local = Offset(loupe.x, loupe.y)
            val x = local.x * (Pad.WIDTH.toFloat() / area.size.width.coerceAtLeast(1))
            val y = local.y * (Pad.HEIGHT.toFloat() / area.size.height.coerceAtLeast(1))
            val sampled = if (x >= 0f && x < Pad.WIDTH && y >= 0f && y < Pad.HEIGHT) {
                pad.front?.getPixel(x.toInt(), y.toInt()) ?: 0
            } else 0
            drawColorLoupe(
                pickerActive = true,
                pickerScreenPos = overlay.localPositionOf(area, local),
                pickerInitialColor = current,
                pickerCurrentColor = if (sampled == 0) Color.Transparent else Color(sampled).copy(alpha = 1f),
                loupeStyle = vm.eyedropperLoupeStyle,
            )
        }
    }
}

private class PaletteLoupe {
    var overlay: LayoutCoordinates? = null
    var area: LayoutCoordinates? = null
    var x by mutableFloatStateOf(Float.NaN)
    var y by mutableFloatStateOf(Float.NaN)
}

@Composable
private fun PaletteHeader(vm: PaintViewModel, pad: Pad, drag: (Offset) -> Unit, embedded: Boolean) {
    val move by rememberUpdatedState(drag)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.tool_mixing_palette),
            modifier = Modifier.weight(1f).pointerInput(pad, embedded) {
                if (embedded) return@pointerInput
                detectDragGestures(onDragEnd = pad::saveLayout) { change, amount ->
                    change.consume()
                    move(amount)
                }
            },
            color = Theme.current.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
        )
        PaintingIconButton(
            R.drawable.ic_undo,
            stringResource(R.string.common_undo),
            onClick = { pad.send(Pad.UNDO) },
            enabled = pad.flags and 1 != 0,
            size = 30.dp,
            iconSize = 17.dp,
        )
        PaintingIconButton(
            R.drawable.ic_redo,
            stringResource(R.string.common_redo),
            onClick = { pad.send(Pad.REDO) },
            enabled = pad.flags and 2 != 0,
            size = 30.dp,
            iconSize = 17.dp,
        )
        PaintingIconButton(
            R.drawable.ic_trash,
            stringResource(R.string.common_clear),
            onClick = { pad.send(Pad.CLEAR) },
            size = 30.dp,
            iconSize = 17.dp,
        )
        if (!embedded) PaintingIconButton(
            R.drawable.ic_x,
            stringResource(R.string.common_close),
            onClick = { vm.mixingPaletteOpen = false },
            size = 30.dp,
            iconSize = 17.dp,
        )
    }
}

@Composable
private fun PaletteMode(pad: Pad) {
    val colors = Theme.current
    RevoSegmentedBar(
        count = 2,
        selectedIndex = if (pad.pigment) 1 else 0,
        onSelect = { pad.chooseMode(it == 1) },
        modifier = Modifier.fillMaxWidth().height(30.dp),
    ) { index, active ->
        Text(
            stringResource(if (index == 0) R.string.mixing_palette_normal else R.string.pigment_mixing),
            modifier = Modifier.align(Alignment.Center),
            fontSize = 12.sp,
            color = if (active) colors.onAccent else colors.text,
        )
    }
}

@Composable
private fun PaletteTools(
    pad: Pad,
    current: Color,
    limit: Float,
    density: Float,
    embedded: Boolean,
    onOpenColor: () -> Unit,
) {
    val colors = Theme.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RevoIconButton(
            description = stringResource(R.string.shortcut_def_panel_color),
            onClick = onOpenColor,
            size = 32.dp,
        ) { _, _ ->
            Box(Modifier.size(22.dp).background(current, CircleShape).border(1.dp, colors.border, CircleShape))
        }
        PaintingIconButton(
            R.drawable.ic_brush,
            stringResource(R.string.tool_brush),
            onClick = { pad.tool = Pad.PAINT },
            selected = pad.tool == Pad.PAINT,
        )
        PaintingIconButton(
            R.drawable.ic_finger_smudge,
            stringResource(R.string.tool_smudge),
            onClick = { pad.tool = Pad.BLEND },
            selected = pad.tool == Pad.BLEND,
        )
        PaintingIconButton(
            R.drawable.ic_picker,
            stringResource(R.string.tool_picker),
            onClick = { pad.tool = Pad.PICK },
            selected = pad.tool == Pad.PICK,
        )
        val sizeLabel = stringResource(R.string.tool_rail_brush_size)
        RevoSlider(
            value = pad.radius,
            onValueChange = { pad.radius = it },
            modifier =
                Modifier.weight(1f).padding(horizontal = 6.dp)
                    .semantics { contentDescription = sizeLabel }
                    .height(20.dp),
            valueRange = 3f..56f,
            onValueChangeFinished = pad::saveLayout,
        )
        if (!embedded) FloatingResizeHandle(
            modifier = Modifier.offset(x = 6.dp, y = 2.dp).size(32.dp),
            onResizeDrag = { dx, dy ->
                val delta = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) dx else dy
                pad.widthDp = (minOf(limit, pad.widthDp) + delta / density).coerceIn(260f, maxOf(limit, 260f))
            },
            onResizeEnd = pad::saveLayout,
        )
    }
}

@Composable
private fun MixingArea(
    vm: PaintViewModel,
    pad: Pad,
    current: Color,
    loupe: PaletteLoupe,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(Theme.corners.md)
    val colors = Theme.current
    val label = stringResource(R.string.mixing_palette_area)
    val color by rememberUpdatedState(current)
    val bounds = remember { Rect() }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    var cursorX by remember { mutableFloatStateOf(Float.NaN) }
    var cursorY by remember { mutableFloatStateOf(Float.NaN) }
    LaunchedEffect(pad) { pad.send(Pad.REFRESH) }
    Canvas(
        modifier.clip(shape).background(Theme.mixingPaper).border(1.dp, colors.border, shape)
            .semantics { contentDescription = label }
            .onGloballyPositioned { loupe.area = it }
            .pointerInput(pad) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val picking = pad.tool == Pad.PICK
                    val scaleX = Pad.WIDTH.toFloat() / size.width.coerceAtLeast(1)
                    val scaleY = Pad.HEIGHT.toFloat() / size.height.coerceAtLeast(1)
                    val direction = vm.eyedropperOffsetDirection
                    val style = vm.eyedropperLoupeStyle
                    val dx = if (picking) computeEyedropperOffsetXDp(direction, isReference = true) * density else 0f
                    val dy = if (picking) computeEyedropperOffsetYDp(direction, style, true) * density else 0f
                    var finished = false
                    try {
                        if (picking) {
                            loupe.x = down.position.x + dx
                            loupe.y = down.position.y + dy
                        } else {
                            cursorX = down.position.x
                            cursorY = down.position.y
                            pad.send(pad.tool, down.position.x * scaleX, down.position.y * scaleY, color.toArgb())
                        }
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            change.consume()
                            val px = change.position.x + dx
                            val py = change.position.y + dy
                            if (picking) {
                                loupe.x = px
                                loupe.y = py
                            } else {
                                cursorX = px
                                cursorY = py
                            }
                            val x = px * scaleX
                            val y = py * scaleY
                            if (!change.pressed) {
                                pad.send(if (picking) Pad.PICK else Pad.FINISH, x, y)
                                finished = true
                                break
                            }
                            if (!picking) pad.send(Pad.MOVE, x, y)
                        }
                    } finally {
                        if (!finished && !picking) pad.send(Pad.CANCEL)
                        loupe.x = Float.NaN
                        cursorX = Float.NaN
                    }
                }
            },
    ) {
        pad.front?.let {
            bounds.set(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawContext.canvas.nativeCanvas.drawBitmap(it, null, bounds, paint)
        }
        if (cursorX.isFinite()) {
            val cursor = Offset(cursorX, cursorY)
            val radius = pad.radius * size.width / Pad.WIDTH
            drawCircle(colors.panel, radius, cursor, style = Stroke(2.dp.toPx()))
            drawCircle(colors.text, radius, cursor, style = Stroke(1.dp.toPx()))
        }
    }
}
