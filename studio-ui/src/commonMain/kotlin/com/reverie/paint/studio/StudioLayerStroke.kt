// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** Android's layer detail controls, backed by an immutable style and the same draft owner as layer opacity. */
@Composable
internal fun StudioLayerStroke(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit, rasterize: () -> Unit,
) {
    val style = layer.node.stroke ?: return
    val document = state.document
    val enabled = !state.busy && document.canEditStroke(index, layer.id)
    var picking by remember(document, layer.id, enabled) { mutableStateOf(false) }
    fun commit(next: LayerStroke) {
        if (!state.busy && state.document === document && document.canEditStroke(index, layer.id) && next != style) {
            edit(LayerEdit.Stroke(index, layer.id, next))
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(Res.drawable.ic_shape_stroke), null, Modifier.size(18.dp), RevoTheme.colors.accent)
        Text(
            stringResource(Res.string.layer_stroke_properties), color = RevoTheme.colors.text,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        )
    }
    @Composable
    fun Parameter(parameter: StrokeParameter) {
        val size = parameter == StrokeParameter.Size
        val title = if (size) Res.string.layer_stroke_size else Res.string.layer_stroke_opacity
        val range = parameter.range.first.toFloat()..parameter.range.last.toFloat()
        LayerSliderControl(state, index, layer, edit, enabled = enabled, stroke = parameter) { control ->
            PaintingLayerOpacity(
                stringResource(title), control.fraction, control::change, control::finish,
                enabled, sliderModifier = control.contactModifier,
            ) {
                PaintingSliderReadout(
                    if (size) "${control.value} px" else "${control.value}%", control.value.toFloat(), range,
                    unit = if (size) "px" else "%", decimals = 0, enabled = enabled,
                ) { value -> commit(parameter.set(style, value.roundToInt())) }
            }
        }
    }
    Parameter(StrokeParameter.Size)
    // The style's own opacity controls alpha. Display and edit the RGB channels independently.
    val color = Color(style.color).copy(alpha = 1f)
    PaintingLayerColorRow(
        color, stringResource(Res.string.layer_stroke_color), color.paletteHex(), enabled, { picking = true },
    )
    if (picking) {
        StudioColorPicker(
            state, stringResource(Res.string.layer_stroke_color_dialog_title), color,
            onConfirm = {
                val rgb = it.toArgb() and 0x00ffffff
                commit(style.copy(color = (style.color and 0xff000000.toInt()) or rgb))
            },
            onDismiss = { picking = false },
        )
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        StudioSegmentedRow(
            stringResource(Res.string.layer_stroke_position),
            listOf(
                0 to stringResource(Res.string.layer_stroke_pos_outside),
                1 to stringResource(Res.string.layer_stroke_pos_inside),
                2 to stringResource(Res.string.layer_stroke_pos_center),
            ),
            style.position, enabled,
        ) { commit(style.copy(position = it)) }
    }
    Parameter(StrokeParameter.Opacity)
    PaintingLayerAction(
        painterResource(Res.drawable.ic_rasterize), stringResource(Res.string.layer_stroke_rasterize),
        enabled && document.canRasterize(index, state.animation.timeline), rasterize,
    )
    PaintingLayerDivider()
}
