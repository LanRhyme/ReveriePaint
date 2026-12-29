// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private val gradientShapes = listOf(
    Res.string.gradients_linear, Res.string.gradients_radial, Res.string.gradients_angle,
    Res.string.gradients_symmetric, Res.string.gradients_diamond,
)

private val StudioGradient.direction get() = if (reverse) LayoutDirection.Rtl else LayoutDirection.Ltr

@Composable
fun StudioGradient.title(): String = stringResource(gradientShapes.getOrElse(kind) { gradientShapes.first() })

@Composable
fun StudioGradientDialog(
    state: StudioState,
    dismiss: () -> Unit,
    importFile: () -> Unit,
    exportFile: (List<GradientColorStop>) -> Unit,
) {
    val gradient = state.gradient
    val stops = gradient.effectiveStops(state)
    val track = remember(stops) { GradientTrack(stops) }
    var selection by remember(state) { mutableIntStateOf(0) }
    val index = selection.coerceIn(stops.indices)
    val selected = stops[index]
    var advanced by remember(state) { mutableStateOf(false) }
    val presetsScroll = rememberScrollState()
    val optionsScroll = rememberScrollState()
    var saved by remember(state) { mutableStateOf<List<GradientColorStop>?>(null) }
    var editingHex by remember(state) { mutableStateOf(false) }
    var picking by remember(state) { mutableStateOf(false) }
    val tap = remember(state) { StopTap() }
    fun applyColor(argb: Int) {
        val updated = stops.toMutableList()
        updated[index] = selected.copy(colorArgb = argb)
        state.gradient = gradient.copy(stops = updated)
    }
    fun rgb(color: Color) {
        applyColor((color.toArgb() and 0xffffff) or (selected.colorArgb and 0xff000000.toInt()))
    }

    if (editingHex) {
        val title = stringResource(Res.string.color_hex)
        val hex = Color(selected.colorArgb).paletteHex().drop(1)
        NameDialog(state, title, hex, { editingHex = false }, { it.matches(Regex("#?[a-fA-F0-9]{6}")) }) {
            rgb(Color(it.removePrefix("#").toInt(16) or 0xff000000.toInt()))
            editingHex = false
        }
        return
    }
    // Arrow and Delete keys belong to the focused stop, never to a canvas tool or a layer.
    StudioInputDialogEffect(state)
    RevoDialogSurface(
        dismiss, maxWidth = if (advanced) 540.dp else 360.dp, shape = RevoSmoothCornerShape(20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (advanced) Res.string.gradients_title else Res.string.gradient_edit_title),
                Modifier.weight(1f), color = RevoTheme.colors.text,
                fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            ActionIcon(
                if (advanced) Icons.Rounded.ArrowBack else Icons.Rounded.Tune,
                stringResource(if (advanced) Res.string.gradient_edit_title else Res.string.common_more), true,
            ) { advanced = !advanced }
            PaintingRailIcon(
                painterResource(Res.drawable.ic_x), stringResource(Res.string.gradients_done), dismiss,
                size = 32.dp, iconSize = 24.dp,
            )
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(if (advanced) optionsScroll else presetsScroll).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (advanced) 10.dp else 16.dp),
        ) {
            if (advanced) {
                GradientOptions(state, saved) { saved = it }
                PackGradients(state) { selection = 0 }
            }
            val preview = stringResource(Res.string.gradients_preview)
            // Revo's RTL track mirrors both the brush and pointer mapping without rounding any stop positions.
            CompositionLocalProvider(LocalLayoutDirection provides gradient.direction) {
                RevoGradientEditor(
                    track.handles, { updates ->
                        val edited = track.edits(updates)
                        if (edited == null || edited.size < stops.size) tap.released = false
                        if (edited != null) state.gradient = gradient.copy(stops = edited)
                    },
                    track.handle(index), { handle ->
                        selection = track.index(handle)
                        if (tap.released && handle >= track.handle(0) &&
                            selection <= state.gradient.effectiveStops(state).lastIndex
                        ) picking = true
                    },
                    tap.observe().semantics { contentDescription = preview }, maxStops = track.capacity,
                )
            }
            if (advanced) StopNavigation(state, track, index) { selection = it }
            StopActions(state, track, index, { picking = true }) { selection = it }
            if (!advanced) {
                StudioFillPresets(state) { selection = 0 }
                RevoTextButton(dismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.common_confirm))
                }
            } else {
                if (gradient.stops.isEmpty()) {
                    Text(stringResource(Res.string.gradients_hint), color = RevoTheme.colors.subText, fontSize = 12.sp)
                } else {
                    StopColor(
                        state, selected, ::rgb, { editingHex = true },
                        move = { state.gradient = gradient.copy(stops = track.move(index, it)) },
                        alpha = { applyColor((selected.colorArgb and 0xffffff) or (it shl 24)) },
                    )
                }
                RevoDivider()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RevoTextButton(importFile) { Text(stringResource(Res.string.gradients_import), fontSize = 12.sp) }
                    RevoTextButton({ exportFile(stops) }) {
                        Text(stringResource(Res.string.gradients_export), fontSize = 12.sp)
                    }
                }
                Text(stringResource(Res.string.gradients_format), color = RevoTheme.colors.subText, fontSize = 12.sp)
            }
        }
    }
    if (picking) {
        StudioColorPicker(
            state, stringResource(Res.string.gradient_set_stop_color), Color(selected.colorArgb),
            onConfirm = { applyColor(it.toArgb()); picking = false },
            onDismiss = { picking = false }, editOpacity = true,
        )
    }
}

/** Revo selects on drag start, deletion and tap. Only a tap release should open the picker. */
private class StopTap {
    var released = false

    fun observe() = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val slop = minOf(6.dp.toPx(), viewConfiguration.touchSlop)
            while (true) {
                val pointer = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                if (pointer.id != down.id || (pointer.position - down.position).getDistance() > slop) break
                if (!pointer.pressed) {
                    released = true
                    try {
                        awaitPointerEvent(PointerEventPass.Final)
                    } finally {
                        released = false
                    }
                    break
                }
            }
        }
    }
}

@Composable
private fun PackGradients(state: StudioState, reset: () -> Unit) {
    val ramps = remember(state.resourcePacks) {
        state.resourcePacks.filter { it.enabled }.flatMap { pack ->
            pack.gradients.map { gradient -> "${pack.name} · ${gradient.name}" to gradient.stops }
        }
    }
    if (ramps.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    Box {
        RevoTextButton({ expanded = true }) { Text(stringResource(Res.string.plugin_pack_gradient)) }
        RevoDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ramps.forEach { (title, stops) ->
                RevoDropdownMenuItem(
                    text = title, selected = state.gradient.stops == stops,
                    onClick = {
                        expanded = false
                        state.gradient = state.gradient.copy(stops = stops)
                        reset()
                    },
                )
            }
        }
    }
}

@Composable
private fun GradientOptions(
    state: StudioState,
    saved: List<GradientColorStop>?,
    save: (List<GradientColorStop>) -> Unit,
) {
    val gradient = state.gradient
    val sources = listOf(
        stringResource(Res.string.gradient_dynamic_fg_trans), stringResource(Res.string.gradient_dynamic_fg_bg),
        stringResource(Res.string.gradient_custom_presets),
    )
    val source = if (gradient.stops.isNotEmpty()) 2 else if (state.fadeToTransparent) 0 else 1
    fun switch(mode: Int) {
        if (mode == source) return
        if (mode == 2) {
            state.gradient = gradient.copy(stops = saved ?: gradient.effectiveStops(state))
        } else {
            if (source == 2) save(gradient.stops)
            state.fadeToTransparent = mode == 0
            state.gradient = gradient.copy(stops = emptyList())
        }
    }
    @Composable
    fun ShapeChoice() {
        Text(stringResource(Res.string.gradients_shape), color = RevoTheme.colors.subText, fontSize = 12.sp)
        RevoSelect(
            gradientShapes.map { stringResource(it) }, gradient.kind,
            { state.gradient = gradient.copy(kind = it) }, Modifier.fillMaxWidth(),
        )
    }
    @Composable
    fun RepeatChoice() {
        Text(stringResource(Res.string.gradients_repeat), color = RevoTheme.colors.subText, fontSize = 12.sp)
        val angular = gradient.kind == 2
        RevoSelect(
            listOf(stringResource(Res.string.gradients_none), stringResource(Res.string.gradients_loop),
                stringResource(Res.string.gradients_mirror)),
            if (angular) 0 else gradient.repeat, { state.gradient = gradient.copy(repeat = it) },
            Modifier.fillMaxWidth(), enabled = !angular,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 312.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { ShapeChoice() }
                    Column(Modifier.weight(1f)) { RepeatChoice() }
                }
                RevoSegmentedBar(sources, source, ::switch)
            } else {
                Column { ShapeChoice() }
                Column { RepeatChoice() }
                RevoSelect(sources, source, ::switch, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun StopNavigation(state: StudioState, track: GradientTrack, index: Int, select: (Int) -> Unit) {
    val gradient = state.gradient
    val stops = track.stops
    val insert = track.insertion(index)
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val reverse = stringResource(Res.string.gradients_reverse)
            RevoCheckbox(
                gradient.reverse, { state.gradient = gradient.copy(reverse = it) },
                Modifier.semantics { contentDescription = reverse },
            )
            Text(reverse, color = RevoTheme.colors.text, fontSize = 12.sp)
        }
        Row(
            Modifier.heightIn(min = 48.dp).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            @Composable
            fun Navigate(left: Boolean) {
                val next = left == gradient.reverse
                val to = if (next) index + 1 else index - 1
                val title = if (next) Res.string.gradients_next else Res.string.gradients_previous
                val icon = if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight
                ActionIcon(icon, stringResource(title), to in stops.indices) { select(to) }
            }
            Navigate(left = true)
            Text("${index + 1} / ${stops.size}", color = RevoTheme.colors.text, fontSize = 12.sp)
            Navigate(left = false)
            ActionIcon(Icons.Rounded.Add, stringResource(Res.string.gradients_add), insert != null) {
                if (insert != null) {
                    val (at, position) = insert
                    val updated = stops.toMutableList()
                    updated.add(at, GradientColorStop(position, state.color.toArgb()))
                    state.gradient = gradient.copy(stops = updated)
                    select(at)
                }
            }
        }
    }
}

@Composable
private fun StopActions(state: StudioState, track: GradientTrack, index: Int, pick: () -> Unit, select: (Int) -> Unit) {
    val gradient = state.gradient
    val stops = track.stops
    // A second digit in the percentage must never wrap the actions and move the track mid-drag.
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val selected = stops[index]
        val title = stringResource(Res.string.gradient_set_stop_color)
        val colors = RevoTheme.colors
        Row(
            Modifier.weight(.46f, fill = false).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .clickable(onClick = pick).semantics { contentDescription = title }
                .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(rememberChecker())
                    .background(Color(selected.colorArgb)).border(1.5.dp, colors.panelHi, CircleShape),
            )
            Text(
                stringResource(Res.string.gradient_stop_pos_format, "${(selected.position * 100).toInt()}%"),
                fontSize = 13.sp, color = colors.text, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(Res.string.gradient_pick_color), fontSize = 12.sp, color = colors.accent,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.weight(.54f, fill = false).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_distribute), stringResource(Res.string.gradient_distribute_stops),
            ) {
                state.gradient = gradient.copy(stops = track.distributed())
            }
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_refresh), stringResource(Res.string.gradient_reverse_btn),
                description = stringResource(Res.string.gradient_reverse_action),
            ) {
                state.gradient = gradient.copy(stops = track.mirrored())
                select(stops.lastIndex - index)
            }
            if (stops.size > 2) {
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_trash), stringResource(Res.string.gradient_delete_stop),
                    danger = true, description = stringResource(Res.string.gradients_remove),
                ) {
                    state.gradient = gradient.copy(stops = stops.toMutableList().also { it.removeAt(index) })
                    select((index - 1).coerceAtLeast(0))
                }
            }
        }
    }
}

@Composable
private fun StopColor(
    state: StudioState,
    selected: GradientColorStop,
    rgb: (Color) -> Unit,
    edit: () -> Unit,
    move: (Float) -> Unit,
    alpha: (Int) -> Unit,
) {
    val color = Color(selected.colorArgb)
    var hsv by remember { mutableStateOf(RevoHsv.fromColor(color)) }
    LaunchedEffect(color) {
        if (hsv.toColor().toArgb() != color.copy(alpha = 1f).toArgb()) hsv = RevoHsv.fromColor(color, hsv.hue)
    }
    @Composable
    fun Picker() {
        RevoHsvPicker(hsv, { hsv = it; rgb(it.toColor()) }, Modifier.size(150.dp))
    }
    @Composable
    fun Controls() {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            val foreground = stringResource(Res.string.gradients_foreground)
            val background = stringResource(Res.string.gradients_background)
            RevoTooltip(foreground) {
                RevoColorDot(state.color, foreground, { rgb(state.color) }, size = 28.dp)
            }
            RevoTooltip(background) {
                RevoColorDot(state.secondaryColor, background, { rgb(state.secondaryColor) }, size = 28.dp)
            }
            RevoTextButton(edit) { Text(color.paletteHex(), fontSize = 12.sp) }
        }
        val percent = (selected.position * 10000).roundToInt()
        val value = "${percent / 100}.${(percent % 100).toString().padStart(2, '0')}%"
        val position = stringResource(Res.string.gradients_position)
        Text("$position  $value", color = RevoTheme.colors.subText, fontSize = 12.sp)
        CompositionLocalProvider(LocalLayoutDirection provides state.gradient.direction) {
            RevoSlider(selected.position, move, Modifier.semantics { contentDescription = position })
        }
        val opacity = stringResource(Res.string.opacity)
        Text("$opacity  ${(color.alpha * 100).roundToInt()}%", color = RevoTheme.colors.subText, fontSize = 12.sp)
        RevoSlider(color.alpha, { alpha((it * 255).roundToInt()) }, Modifier.semantics { contentDescription = opacity })
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 340.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Picker()
                Column(Modifier.weight(1f)) { Controls() }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Picker()
                Column(Modifier.fillMaxWidth()) { Controls() }
            }
        }
    }
}
