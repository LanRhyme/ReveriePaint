// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal data class Hsv(val hue: Float, val saturation: Float, val value: Float) {
    val color get() = Color.hsv(hue, saturation, value)

    companion object {
        fun from(color: Color, fallback: Float): Hsv {
            val r = color.red
            val g = color.green
            val b = color.blue
            val max = maxOf(r, g, b)
            val delta = max - minOf(r, g, b)
            if (delta == 0f) return Hsv(fallback, 0f, max)
            val h = when (max) {
                r -> (g - b) / delta
                g -> (b - r) / delta + 2f
                else -> (r - g) / delta + 4f
            }
            return Hsv((h * 60f + 360f) % 360f, delta / max, max)
        }
    }
}

internal val palette = listOf(
    0x152031, 0x42526B, 0x778BAA, 0xB4C3D2, 0xDCE3EC, 0xF9F2E8, 0xFFFFFF, 0x000000,
    0xC94257, 0xE67743, 0xF5BB54, 0xA1BF68, 0x49AD98, 0x548ADD, 0x7564BB, 0xC970AA,
    0xF3A3A1, 0xF7BE8F, 0xFAE7A1, 0xD2E3B8, 0xA3DCD7, 0xA0C3F4, 0xBFB6E9, 0xF3BDDB,
).map { Color(it or 0xFF000000.toInt()) }

private fun Modifier.planeInput(onStart: () -> Unit, change: (Float, Float) -> Unit) =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (size.width <= 0 || size.height <= 0) return@awaitEachGesture
            onStart()
            var point = down
            while (point.pressed && point.position.x.isFinite() && point.position.y.isFinite()) {
                change(
                    (point.position.x / size.width).coerceIn(0f, 1f),
                    (point.position.y / size.height).coerceIn(0f, 1f),
                )
                point.consume()
                point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            }
        }
    }

@Composable
fun StudioColorPanel(state: StudioState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val controls = if (state.tool.gradient) 222.dp else 170.dp
        ColorControls(state, (maxHeight - controls).coerceIn(66.dp, 260.dp))
    }
}

@Composable
private fun ColorControls(state: StudioState, fieldHeight: androidx.compose.ui.unit.Dp) {
    var hsv by remember { mutableStateOf(Hsv.from(state.color, 0f)) }
    LaunchedEffect(state.color) {
        if (state.color.toArgb() != hsv.color.toArgb()) hsv = Hsv.from(state.color, hsv.hue)
    }
    fun select(next: Hsv) {
        hsv = next
        state.color = next.color
    }
    val hueBand = remember { Brush.horizontalGradient(List(7) { Color.hsv(it * 60f, 1f, 1f) }) }
    val hex = (state.color.toArgb() and 0xffffff).toString(16).padStart(6, '0').uppercase()
    var edit by remember { mutableStateOf(false) }
    if (edit) {
        val label = stringResource(Res.string.color_hex)
        NameDialog(state, label, hex, { edit = false }, { it.removePrefix("#").matches(Regex("[a-fA-F0-9]{6}")) }) {
            state.selectColor(Color(it.removePrefix("#").toInt(16) or 0xFF000000.toInt()))
            edit = false
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val swap = stringResource(Res.string.palette_swap)
            RevoColorDot(state.color, stringResource(Res.string.color_hex), { edit = true }, size = 34.dp)
            RevoColorDot(state.previousColor, swap, { state.selectColor(state.previousColor) }, size = 28.dp)
            ActionIcon(Icons.Rounded.SwapHoriz, swap) { state.selectColor(state.previousColor) }
            Spacer(Modifier.weight(1f))
            RevoTextButton(onClick = { edit = true }) { Text("#$hex", fontSize = 12.sp) }
        }
        if (state.tool.gradient) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.gradient.stops.isEmpty()) {
                    RevoSegmentedBar(
                        listOf(
                            stringResource(Res.string.gradient_to_color),
                            stringResource(Res.string.gradient_to_alpha),
                        ),
                        if (state.fadeToTransparent) 1 else 0, { state.fadeToTransparent = it == 1 },
                        Modifier.weight(1f),
                    )
                } else {
                    Text(stringResource(Res.string.gradients_custom), Modifier.weight(1f), fontSize = 12.sp)
                }
                ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.gradients_title), !state.busy) {
                    state.editingGradient = true
                }
            }
        }
        val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
        Canvas(
            Modifier.fillMaxWidth().height(fieldHeight).clip(shape)
                .planeInput({ state.previousColor = state.color }) { x, y ->
                    select(hsv.copy(saturation = x, value = 1 - y))
                },
        ) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hsv.hue, 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val p = Offset(hsv.saturation * size.width, (1f - hsv.value) * size.height)
            drawCircle(Color.Black.copy(.55f), 6.dp.toPx(), p, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, 6.dp.toPx(), p, style = Stroke(1.5.dp.toPx()))
        }
        Canvas(
            Modifier.fillMaxWidth().height(16.dp).clip(shape)
                .planeInput({ state.previousColor = state.color }) { x, _ -> select(hsv.copy(hue = x * 360f)) },
        ) {
            drawRect(hueBand)
            val x = (hsv.hue / 360f * size.width).coerceIn(0f, size.width)
            drawLine(Color.Black.copy(.55f), Offset(x, 0f), Offset(x, size.height), 5.dp.toPx())
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 3.dp.toPx())
        }
        StudioPaletteSwatches(state)
    }
}

@Composable
fun StudioBrushPanel(state: StudioState) {
    val colors = RevoTheme.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StudioStampButton(state)
        BrushTip.entries.forEach { brush ->
            val selected = state.stamps.selectedId == null && state.tip == brush
            Row(
                Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(if (selected) colors.accent.copy(.22f) else colors.panelHi)
                    .clickable {
                        state.tool = StudioTool.Brush
                        state.stamps.select(null)
                        state.tip = brush
                        state.diameter = brush.diameter
                    }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(brush.title), color = if (selected) colors.accentHi else colors.text,
                    modifier = Modifier.weight(1f), fontSize = 13.sp,
                )
                Canvas(Modifier.weight(1f).height(30.dp)) {
                    val line = if (selected) colors.accentHi else colors.subText
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(8.dp.toPx(), size.height * .65f)
                        cubicTo(
                            size.width * .45f, -size.height * .25f, size.width * .55f,
                            size.height * 1.25f, size.width - 8.dp.toPx(), size.height * .35f,
                        )
                    }
                    when (brush) {
                        BrushTip.Soft -> for (i in 1..8) {
                            drawPath(path, line.copy(.13f), style = Stroke((i * 2).dp.toPx(), cap = StrokeCap.Round))
                        }
                        BrushTip.Pencil -> drawPath(path, line, style = Stroke(1.4.dp.toPx()))
                        BrushTip.Spray -> for (i in 1..65) {
                            val x = i / 66f
                            val y = .5f + kotlin.math.sin(x * 6.28f) * .16f + ((i * 137 % 29) - 14) * .016f
                            drawCircle(line.copy(.7f), 1.dp.toPx(), Offset(x * size.width, y * size.height))
                        }
                        BrushTip.Calligraphy -> drawPath(path, line, style = Stroke(7.dp.toPx()))
                        BrushTip.Pigment -> drawPath(
                            path, Brush.horizontalGradient(listOf(state.color, colors.accentHi)),
                            style = Stroke(9.dp.toPx(), cap = StrokeCap.Round),
                        )
                        BrushTip.Round -> drawPath(path, line, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
        }
        Text(stringResource(Res.string.brush_size) + "   " + state.diameterText, fontSize = 12.sp)
        RevoSlider(state.diameter, { state.diameter = it }, valueRange = 1f..512f)
        Text(stringResource(Res.string.opacity) + "   ${(state.opacity * 100).roundToInt()}%", fontSize = 12.sp)
        RevoSlider(state.opacity, { state.opacity = it }, valueRange = .01f..1f)
        StudioSmoothing(state)
    }
}

@Composable
fun StudioLayers(
    state: StudioState,
    add: () -> Unit,
    onEdit: (LayerEdit) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LayerControls(state, add, onEdit, compact = maxHeight < 225.dp)
    }
}

@Composable
private fun LayerControls(
    state: StudioState,
    add: () -> Unit,
    onEdit: (LayerEdit) -> Unit,
    compact: Boolean,
) {
    val doc = state.document
    val active = doc.active
    val current = doc.current ?: return
    val colors = RevoTheme.colors
    val list = rememberLazyListState()
    var rename by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val deleteTitle = stringResource(Res.string.delete_layer)
    val renameTitle = stringResource(Res.string.rename_layer)
    if (rename) {
        NameDialog(state, renameTitle, current.name, { rename = false }, { it.isNotBlank() && it.length <= 1024 }) {
            onEdit(LayerEdit.Rename(active, it))
            rename = false
        }
    }
    if (remove) {
        RevoConfirmDialog(
            deleteTitle, current.name, deleteTitle, stringResource(Res.string.cancel),
            onConfirm = {
                remove = false
                onEdit(LayerEdit.Remove(active))
            }, onDismissRequest = { remove = false }, isDestructive = true,
        )
    }

    LaunchedEffect(active, doc.layers.size) {
        val at = doc.layers.lastIndex - active
        if (list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.requestScrollToItem(at)
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = if (compact) 2.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ActionIcon(Icons.Rounded.Add, stringResource(Res.string.add_layer), onClick = add)
            ActionIcon(Icons.Rounded.Edit, renameTitle) { rename = true }
            ActionIcon(Icons.Rounded.KeyboardArrowUp, stringResource(Res.string.layer_up),
                active < doc.layers.lastIndex) {
                onEdit(LayerEdit.Move(active, active + 1))
            }
            ActionIcon(Icons.Rounded.KeyboardArrowDown, stringResource(Res.string.layer_down), active > 0) {
                onEdit(LayerEdit.Move(active, active - 1))
            }
            ActionIcon(Icons.Rounded.DeleteOutline, deleteTitle, doc.layers.size > 1 && !current.locked) {
                remove = true
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            var choosing by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                RevoTextButton({ choosing = true }, Modifier.fillMaxWidth().height(34.dp)) {
                    Text(stringResource(current.blend.title), fontSize = 12.sp)
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp))
                }
                RevoDropdownMenu(choosing, { choosing = false }) {
                    LayerMode.entries.forEach { mode ->
                        RevoDropdownMenuItem(
                            stringResource(mode.title), selected = mode == current.blend,
                            onClick = {
                                choosing = false
                                onEdit(LayerEdit.Blend(active, mode))
                            },
                        )
                    }
                }
            }
            ActionIcon(
                Icons.Rounded.GridOn, stringResource(
                    if (current.alphaLocked) Res.string.alpha_locked else Res.string.alpha_lock,
                ), selected = current.alphaLocked,
            ) { onEdit(LayerEdit.AlphaLock(active, !current.alphaLocked)) }
        }
        var opacity by remember(current.id, current.opacity) { mutableIntStateOf(current.opacity) }
        RevoQuickSlider(
            opacity / 255f, { opacity = (it * 255).roundToInt() },
            stringResource(Res.string.opacity), "${(opacity * 100f / 255).roundToInt()}%",
            modifier = Modifier.fillMaxWidth().height(if (compact) 18.dp else 26.dp),
            onValueChangeFinished = {
                if (current.opacity != opacity) onEdit(LayerEdit.Opacity(active, opacity))
            },
        )
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items(doc.layers.size, key = { doc.layers[doc.layers.lastIndex - it].id }) { reverse ->
                val index = doc.layers.lastIndex - reverse
                val layer = doc.layers[index]
                val selected = index == active
                Row(
                    Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                        .background(if (selected) colors.accent.copy(.2f) else colors.panelHi.copy(.55f))
                        .clickable { onEdit(LayerEdit.Select(index)) }.padding(if (compact) 0.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionIcon(
                        if (layer.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        stringResource(if (layer.visible) Res.string.layer_hidden else Res.string.layer_visible),
                    ) { onEdit(LayerEdit.Show(index, !layer.visible)) }
                    layer.preview?.let { bitmap ->
                        androidx.compose.foundation.Image(
                            bitmap, null,
                            Modifier.size(32.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                                .background(colors.hairline),
                        )
                    }
                    Text(
                        layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (index + 1) },
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        color = if (layer.visible) colors.text else colors.subText,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("${(layer.opacity * 100f / 255).roundToInt()}%", color = colors.subText, fontSize = 11.sp)
                    ActionIcon(
                        if (layer.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        stringResource(if (layer.locked) Res.string.layer_unlock else Res.string.layer_locked),
                    ) { onEdit(LayerEdit.Lock(index, !layer.locked)) }
                }
            }
        }
    }
}

@Composable
internal fun NameDialog(
    state: StudioState,
    title: String,
    initial: String,
    dismiss: () -> Unit,
    valid: (String) -> Boolean,
    apply: (String) -> Unit,
) {
    DisposableEffect(state) {
        state.editingText = true
        onDispose { state.editingText = false }
    }
    var value by remember { mutableStateOf(initial) }
    RevoDialogSurface(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, color = RevoTheme.colors.text, fontWeight = FontWeight.Bold)
            RevoTextInput(value, { value = it }, title)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ apply(value.trim()) }, enabled = valid(value.trim())) {
                    Text(stringResource(Res.string.confirm))
                }
            }
        }
    }
}
