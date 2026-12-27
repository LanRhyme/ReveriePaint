// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

private fun EncloseFillRegionMode.title(short: Boolean) = when (this) {
    EncloseFillRegionMode.ALL -> if (short) Res.string.enclose_fill_mode_all_short else Res.string.enclose_fill_mode_all
    EncloseFillRegionMode.TRANSPARENT ->
        if (short) Res.string.enclose_fill_mode_transparent_short else Res.string.enclose_fill_mode_transparent
    EncloseFillRegionMode.SPECIFIC_COLOR ->
        if (short) Res.string.enclose_fill_mode_specific_color_short else Res.string.enclose_fill_mode_specific_color
    EncloseFillRegionMode.EXCEPT_SPECIFIC_COLOR ->
        if (short) Res.string.enclose_fill_mode_except_specific_color_short
        else Res.string.enclose_fill_mode_except_specific_color
}

private val EncloseFillRegionMode.usesColor: Boolean
    get() = this == EncloseFillRegionMode.SPECIFIC_COLOR || this == EncloseFillRegionMode.EXCEPT_SPECIFIC_COLOR

/** Both hosts provide the draggable capsule. Picking a target takes a snapshot of the current brush color. */
@Composable
fun PaintingEncloseFillPanel(
    options: EncloseFillOptions,
    onChange: (EncloseFillOptions) -> Unit,
    brushColor: Int,
    modifier: Modifier = Modifier,
    allowReference: Boolean = true,
) {
    val settings = options.normalized(allowReference)
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.widthIn(max = 340.dp)) {
        val compact = maxWidth < 292.dp
        val button = if (compact) Modifier.width(44.dp) else Modifier
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) },
                    items = listOf(
                        PaintingToolItem(
                            false, Res.drawable.ic_enclose_fill, stringResource(Res.string.enclose_fill_action_fill),
                        ),
                        PaintingToolItem(
                            true, Res.drawable.ic_eraser, stringResource(Res.string.enclose_fill_action_erase),
                        ),
                    ),
                    selected = settings.erase, onSelect = { onChange(settings.copy(erase = it)) },
                    modifier = button, active = true, compact = compact, showLabel = !compact,
                )
                PaintingSampleLayerMenu(
                    value = settings.sampleLayers, onSelect = { onChange(settings.copy(sampleLayers = it)) },
                    allowReference = allowReference, compact = compact, short = true,
                )
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) },
                    items = EncloseFillRegionMode.entries.map {
                        val icon = if (it.usesColor) Res.drawable.ic_picker else Res.drawable.ic_enclose_fill
                        PaintingToolItem(it, icon, stringResource(it.title(short = false)))
                    },
                    selected = settings.regionMode, onSelect = { onChange(settings.copy(regionMode = it)) },
                    labelOverride = if (compact) null else stringResource(settings.regionMode.title(short = true)),
                    modifier = button, active = true, compact = compact, showLabel = !compact,
                )
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_sliders),
                    label = stringResource(if (open) Res.string.selection_collapse else Res.string.selection_props),
                    modifier = button, active = open, compact = compact, showLabel = !compact,
                    onClick = { open = !open },
                )
            }
            if (open) {
                Column(
                    Modifier.width(340.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PaintingToolAmount(
                        title = Res.string.fill_close_gap, value = settings.closeGap.toFloat(),
                        range = EncloseFillOptions.GAP,
                        onValue = { onChange(settings.copy(closeGap = it.toInt())) }, labelWidth = 48.dp,
                    )
                    if (settings.regionMode.usesColor) {
                        TargetColorRow(settings.specificColor) { onChange(settings.copy(specificColor = brushColor)) }
                    }
                    PaintingToolAmount(
                        title = Res.string.fill_tolerance, value = settings.tolerance.toFloat(),
                        range = FillOptions.TOLERANCE, unit = "",
                        onValue = { onChange(settings.copy(tolerance = it.toInt())) }, labelWidth = 48.dp,
                    )
                    PaintingToolAmount(
                        title = Res.string.fill_expand, value = settings.expand.toFloat(), range = FillOptions.EXPAND,
                        onValue = { onChange(settings.copy(expand = it.toInt())) }, labelWidth = 48.dp,
                    )
                    PaintingToolAmount(
                        title = Res.string.fill_feather, value = settings.feather.toFloat(),
                        range = FillOptions.FEATHER,
                        onValue = { onChange(settings.copy(feather = it.toInt())) }, labelWidth = 48.dp,
                    )
                    StudioSwitchItem(
                        label = stringResource(Res.string.enclose_fill_include_contour),
                        checked = settings.includeContour, textMain = RevoTheme.colors.subText, labelFontSize = 12.sp,
                        onCheckedChange = { onChange(settings.copy(includeContour = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TargetColorRow(argb: Int, onPick: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .background(colors.panelHi).clickable(role = Role.Button, onClick = onPick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.enclose_fill_use_current_color),
            Modifier.weight(1f), color = colors.text, fontSize = 11.sp,
        )
        Box(Modifier.size(16.dp).clip(CircleShape).background(Color(argb)).border(1.dp, colors.hairline, CircleShape))
    }
}
