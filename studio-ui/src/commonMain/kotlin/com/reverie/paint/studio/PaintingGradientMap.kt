// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal class GradientMapPreset(
    val name: StringResource,
    colors: List<Pair<Float, Color>>,
) {
    val stops = colors.map { (position, color) -> GradientColorStop(position, color.toArgb()) }
}

internal val gradientMapPresets = listOf(
    GradientMapPreset(
        Res.string.gradient_preset_sunset_gold,
        listOf(
            0.0f to Color(0xFF2C0B38),
            0.35f to Color(0xFFB82E55),
            0.7f to Color(0xFFE88A35),
            1.0f to Color(0xFFFFF6A5),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_cyber_neon,
        listOf(
            0.0f to Color(0xFF0F052A),
            0.4f to Color(0xFF8A148D),
            0.8f to Color(0xFF00E5FF),
            1.0f to Color(0xFFFFFFFF),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_deep_sea_blue,
        listOf(
            0.0f to Color(0xFF061426),
            0.45f to Color(0xFF0A4F6B),
            0.8f to Color(0xFF26A69A),
            1.0f to Color(0xFFE0F7FA),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_vintage,
        listOf(
            0.0f to Color(0xFF2E1C0C),
            0.4f to Color(0xFF704E2E),
            0.75f to Color(0xFFC4A47C),
            1.0f to Color(0xFFFBF4E8),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_lava,
        listOf(
            0.0f to Color(0xFF100000),
            0.3f to Color(0xFF800000),
            0.65f to Color(0xFFFF4500),
            1.0f to Color(0xFFFFFF80),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_dreamy_purple,
        listOf(
            0.0f to Color(0xFF2D1436),
            0.45f to Color(0xFF8B5E83),
            0.8f to Color(0xFFE8B4B8),
            1.0f to Color(0xFFFFF0F5),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_forest_green,
        listOf(
            0.0f to Color(0xFF0A2218),
            0.4f to Color(0xFF1B5E3C),
            0.75f to Color(0xFF7CB342),
            1.0f to Color(0xFFF1F8E9),
        ),
    ),
    GradientMapPreset(
        Res.string.gradient_preset_bw_film,
        listOf(
            0.0f to Color(0xFF000000),
            0.5f to Color(0xFF808080),
            1.0f to Color(0xFFFFFFFF),
        ),
    ),
)

@Composable
fun PaintingGradientMap(
    stops: List<GradientColorStop>,
    reverse: Boolean,
    update: (List<GradientColorStop>, Boolean) -> Unit,
) {
    PaintingGradientMap(stops, reverse, { color, apply, dismiss -> GradientMapColor(color, apply, dismiss) }, update)
}

/** Android supplies the full canvas color picker, including its palettes and recent colors. */
@Composable
fun PaintingGradientMap(
    stops: List<GradientColorStop>,
    reverse: Boolean,
    picker: @Composable (Color, (Color) -> Unit, () -> Unit) -> Unit,
    update: (List<GradientColorStop>, Boolean) -> Unit,
) {
    val ramp = stops.takeIf(EditableGradient::validStops) ?: gradientMapPresets.first().stops
    val track = remember(ramp) { GradientTrack(ramp) }
    var selection by remember { mutableIntStateOf(0) }
    var choosing by remember { mutableStateOf(false) }
    val index = selection.coerceIn(ramp.indices)
    val selected = ramp[index]
    val direction = if (reverse) LayoutDirection.Rtl else LayoutDirection.Ltr
    fun edit(next: List<GradientColorStop>, at: Int = index) {
        if (!EditableGradient.validStops(next)) return
        selection = at.coerceIn(next.indices)
        if (next != stops) update(next, reverse)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val preview = stringResource(Res.string.gradients_preview)
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            RevoGradientEditor(
                track.handles, { track.edits(it)?.let { next -> edit(next) } },
                track.handle(index), { selection = track.index(it) },
                Modifier.semantics { contentDescription = preview }, maxStops = track.capacity,
            )
        }
        GradientMapActions(
            selected, reverse, ramp.size > 2, ramp.size < EditableGradient.MAX_STOPS,
            choose = { choosing = true },
            flip = { update(ramp, !reverse) },
            remove = { if (ramp.size > 2) edit(ramp.toMutableList().also { it.removeAt(index) }, index - 1) },
            add = {
                track.insertion(index)?.let { (at, x) ->
                    val a = ramp.getOrNull(at - 1) ?: ramp.first()
                    val b = ramp.getOrNull(at) ?: ramp.last()
                    val color = Color(a.colorArgb)
                    val other = Color(b.colorArgb)
                    // The insert action bisects the selected segment, or the widest available gap.
                    val sample = Color(
                        (color.red + other.red) / 2, (color.green + other.green) / 2,
                        (color.blue + other.blue) / 2, (color.alpha + other.alpha) / 2,
                    )
                    edit(ramp.toMutableList().also { it.add(at, GradientColorStop(x, sample.toArgb())) }, at)
                }
            },
        )
        val position = stringResource(Res.string.gradients_position)
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            RevoSlider(
                selected.position, { edit(track.move(index, it)) },
                Modifier.fillMaxWidth().semantics { contentDescription = position },
            )
        }
        Text(
            stringResource(Res.string.gradient_load_classic_presets),
            color = RevoTheme.colors.subText, fontSize = 11.sp,
        )
        GradientMapPresets { edit(it, 0) }
    }
    if (choosing) {
        picker(Color(selected.colorArgb), { color ->
            edit(ramp.toMutableList().also { it[index] = selected.copy(colorArgb = color.toArgb()) })
        }, { choosing = false })
    }
}

@Composable
private fun GradientMapActions(
    selected: GradientColorStop,
    reverse: Boolean,
    canDelete: Boolean,
    canAdd: Boolean,
    choose: () -> Unit,
    flip: () -> Unit,
    remove: () -> Unit,
    add: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val title = stringResource(Res.string.gradient_set_stop_color)
    val flipLabel = stringResource(Res.string.gradient_reverse_action)
    val deleteLabel = stringResource(Res.string.gradient_delete_stop)
    @Composable
    fun StopLabel(modifier: Modifier) {
        Row(
            modifier.clip(shape).clickable(onClick = choose)
                .semantics { contentDescription = title }.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(24.dp).clip(shape).background(rememberChecker()).background(Color(selected.colorArgb)))
            Column {
                Text(
                    stringResource(Res.string.gradient_stop_pos_format, "${(selected.position * 100).roundToInt()}%"),
                    color = colors.text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                )
                Text(
                    stringResource(Res.string.gradient_tap_to_adjust_color), color = colors.accent,
                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    @Composable
    fun Actions(compact: Boolean) {
        val addLabel = stringResource(Res.string.gradient_map_add_stop)
        RevoIconButton(addLabel, add, size = 28.dp, enabled = canAdd) { tint, _ ->
            Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(14.dp), tint)
        }
        RevoTextButton(flip, Modifier.semantics { contentDescription = flipLabel }, primary = reverse) {
            Icon(painterResource(Res.drawable.ic_flip_h), null, Modifier.size(14.dp))
            if (!compact) Text(stringResource(Res.string.gradient_reverse_btn), fontSize = 11.sp)
        }
        RevoTextButton(
            remove, Modifier.semantics { contentDescription = deleteLabel },
            enabled = canDelete, contentColor = colors.error,
        ) {
            Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(14.dp))
            if (!compact) Text(stringResource(Res.string.common_delete), fontSize = 11.sp)
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(shape).background(colors.panelHi).padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        val compact = maxWidth < 308.dp
        val stacked = maxWidth < 224.dp
        Column {
            if (stacked) StopLabel(Modifier.fillMaxWidth())
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!stacked) StopLabel(Modifier.weight(1f))
                Actions(compact)
            }
        }
    }
}

@Composable
private fun GradientMapPresets(apply: (List<GradientColorStop>) -> Unit) {
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        gradientMapPresets.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { preset ->
                    val brush = remember(preset) {
                        val stops = preset.stops.map { it.position to Color(it.colorArgb) }
                        Brush.horizontalGradient(*stops.toTypedArray())
                    }
                    Row(
                        Modifier.weight(1f).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi).clickable { apply(preset.stops) }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(20.dp, 12.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                            .background(brush))
                        Text(
                            stringResource(preset.name), color = colors.text, fontSize = 10.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GradientMapColor(initial: Color, apply: (Color) -> Unit, dismiss: () -> Unit) {
    val colors = RevoTheme.colors
    var hsv by remember { mutableStateOf(RevoHsv.fromColor(initial)) }
    var alpha by remember { mutableFloatStateOf(initial.alpha) }
    var hex by remember { mutableStateOf(initial.paletteHex()) }
    fun parse(text: String) = text.removePrefix("#").takeIf {
        it.length == 6 && it.all { c -> c in '0'..'9' || c.lowercaseChar() in 'a'..'f' }
    }?.toIntOrNull(16)
    val rgb = parse(hex)
    val title = stringResource(Res.string.gradient_set_stop_color)
    RevoDialogSurface(dismiss, maxWidth = 340.dp) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = colors.text)
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RevoHsvPicker(hsv, {
                hsv = it
                hex = it.toColor().paletteHex()
            }, Modifier.size(172.dp))
            val opacity = stringResource(Res.string.opacity)
            Text("$opacity  ${(alpha * 100).roundToInt()}%", color = colors.subText, fontSize = 12.sp)
            RevoSlider(alpha, { alpha = it }, Modifier.semantics { contentDescription = opacity })
            RevoTextInput(hex, { text ->
                hex = text
                parse(text)?.let { hsv = RevoHsv.fromColor(Color(it or 0xff000000.toInt()), hsv.hue) }
            }, stringResource(Res.string.color_hex))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.common_cancel)) }
            RevoTextButton(
                {
                    if (rgb != null) {
                        apply(Color(rgb or ((alpha * 255).roundToInt() shl 24)))
                        dismiss()
                    }
                },
                primary = true, enabled = rgb != null,
            ) { Text(stringResource(Res.string.confirm)) }
        }
    }
}
