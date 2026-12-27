// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.home.revo
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.RectangleShape

@Composable
internal fun Modifier.railBorder(embedded: Boolean): Modifier =
    if (embedded) glassBorder(RectangleShape) else this

internal val StudioTool.icon: ImageVector
    @Composable get() = when (this) {
        StudioTool.Brush -> vectorResource(Res.drawable.ic_brush)
        StudioTool.Eraser -> vectorResource(Res.drawable.ic_eraser)
        StudioTool.Fill -> vectorResource(Res.drawable.ic_fill)
        StudioTool.LinearGradient -> Icons.Rounded.Gradient
        StudioTool.RadialGradient -> Icons.Rounded.BlurCircular
        StudioTool.Picker -> vectorResource(Res.drawable.ic_droplet)
        StudioTool.Line -> Icons.AutoMirrored.Rounded.ShowChart
        StudioTool.Rectangle -> Icons.Rounded.CropSquare
        StudioTool.Ellipse -> Icons.Rounded.RadioButtonUnchecked
        StudioTool.Select -> vectorResource(Res.drawable.ic_lasso)
        StudioTool.Move -> Icons.Rounded.OpenWith
        StudioTool.Hand -> Icons.Rounded.PanTool
        StudioTool.Liquify -> Icons.Rounded.Waves
    }

@Composable
internal fun ActionIcon(
    icon: ImageVector,
    title: String,
    enabled: Boolean = true,
    selected: Boolean? = null,
    placement: RevoTooltipPlacement = RevoTooltipPlacement.Above,
    onClick: () -> Unit,
) {
    RevoTooltip(title, placement = placement) {
        PaintingRailIcon(
            rememberVectorPainter(icon), title, onClick, enabled = enabled, selected = selected,
        )
    }
}

internal val compactTools = listOf(
    StudioTool.Brush, StudioTool.Eraser, StudioTool.Picker, StudioTool.Fill, StudioTool.Select,
)

@Composable
fun StudioTools(state: StudioState, flow: RailFlow) {
    val tools = compactTools + null
    val button: @Composable (StudioTool?) -> Unit = { tool ->
        if (tool == null) {
            var open by remember { mutableStateOf(false) }
            Box {
                ActionIcon(
                    if (state.tool in compactTools) vectorResource(Res.drawable.ic_menu) else state.tool.icon,
                    stringResource(Res.string.style_tools), selected = state.tool !in compactTools,
                ) { open = true }
                RevoDropdownMenu(open, { open = false }) {
                    StudioTool.entries.forEach { entry ->
                        RevoDropdownMenuItem(
                            stringResource(entry.title), selected = state.tool == entry,
                            leadingIcon = { Icon(entry.icon, null, Modifier.size(18.dp)) },
                            trailingIcon = { Text(state.shortcuts.primary(entry), fontSize = 11.sp) },
                            onClick = { open = false; state.tool = entry },
                        )
                    }
                }
            }
        } else {
            val label = stringResource(tool.title)
            val hotkey = state.shortcuts.primary(tool)
            val title = if (hotkey.isEmpty()) label else "$label  ($hotkey)"
            if (tool == StudioTool.Brush && state.tool == tool) {
                QuickEditor(state, DockItem.BRUSH, tool.icon, title, selected = true) { StudioBrushPanel(state) }
            } else {
                ActionIcon(
                    tool.icon, title, selected = state.tool == tool,
                    placement = if (flow.vertical) RevoTooltipPlacement.End else RevoTooltipPlacement.Below,
                ) { state.tool = tool }
            }
        }
    }
    val strip = if (flow.vertical) {
        Modifier.fillMaxWidth().padding(vertical = 4.dp).verticalScroll(rememberScrollState())
    } else {
        Modifier.fillMaxHeight().padding(horizontal = 4.dp).horizontalScroll(rememberScrollState())
    }
    Box(Modifier.fillMaxSize().railBorder(state.studio)) {
        ToolButtonStrip(strip, !flow.vertical, flow.lanes) { tools.forEach { button(it) } }
    }
}

@Composable
fun StudioSliders(state: StudioState, flow: RailFlow, includeColor: Boolean = false) {
    val sliders = state.appearance.panels
    val orientation = if (flow.vertical) Orientation.Vertical else Orientation.Horizontal
    val liquify = state.tool == StudioTool.Liquify
    val limits = state.brushLimits
    val scale = remember(limits) { BrushSizeScale(limits.minimum, limits.effectiveMaximum) }
    val diameter: @Composable (Modifier) -> Unit = { modifier ->
        RevoQuickSlider(
            if (liquify) state.liquify.position else scale.fraction(state.diameter.toDouble()),
            {
                if (liquify) state.liquify = state.liquify.adjusted(it)
                else state.diameter = scale.size(it).toFloat()
            },
            stringResource(Res.string.brush_size),
            if (liquify) state.liquify.sizeText else state.diameterText, modifier, orientation,
            style = sliders.sliderStyle.revo(), tapered = true,
        )
    }
    val opacity: @Composable (Modifier) -> Unit = { modifier ->
        val value = if (liquify) state.liquify.strength else state.opacity
        RevoQuickSlider(
            value, {
                if (liquify) state.liquify = state.liquify.copy(strength = it.coerceAtLeast(.05f))
                else state.opacity = it.coerceAtLeast(.01f)
            },
            stringResource(if (liquify) Res.string.liquify_strength else Res.string.opacity),
            "${(value * 100).roundToInt()}%", modifier, orientation, style = sliders.sliderStyle.revo(),
        )
    }
    if (includeColor) {
        val length = sliders.sliderHeight.dp
        PaintingSliderRail(
            Modifier.fillMaxSize().railBorder(state.studio), !flow.vertical, flow.lanes,
            color = {
                QuickEditor(
                    state, DockItem.COLOR, Icons.Rounded.Palette, stringResource(Res.string.panel_color), state.color,
                    railSwatch = true,
                ) { StudioColorPanel(state) }
            },
            sizeSlider = { PaintingQuickSliderGroup(!flow.vertical, "S", length, diameter) },
            secondary = { PaintingQuickSliderGroup(!flow.vertical, "O", length, opacity) },
        )
        return
    }
    if (flow.vertical) {
        if (flow.lanes >= 2) {
            Row(
                Modifier.fillMaxSize().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                diameter(Modifier.fillMaxHeight().width(26.dp))
                opacity(Modifier.fillMaxHeight().width(26.dp))
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                diameter(Modifier.weight(1f).width(26.dp))
                opacity(Modifier.weight(1f).width(26.dp))
            }
        }
    } else {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            diameter(Modifier.weight(1f).height(26.dp))
            opacity(Modifier.weight(1f).height(26.dp))
        }
    }
}

private val panelTitles = mapOf(
    DockItem.CANVAS to Res.string.panel_canvas,
    DockItem.TOP to Res.string.panel_top,
    DockItem.TOOLS to Res.string.panel_tools,
    DockItem.SLIDERS to Res.string.panel_sliders,
    DockItem.COLOR to Res.string.panel_color,
    DockItem.LAYERS to Res.string.panel_layers,
    DockItem.BRUSH to Res.string.panel_brushes,
    DockItem.REFERENCE to Res.string.panel_reference,
    DockItem.QUICK_ACTION to Res.string.quick_actions,
    DockItem.QUICK_BRUSH to Res.string.quick_brushes,
    DockItem.QUICK_COLOR to Res.string.quick_color,
    DockItem.QUICK_OKLCH to Res.string.quick_oklch,
    DockItem.QUICK_LAYER to Res.string.quick_layers,
    DockItem.MIXING to Res.string.panel_mixing,
    DockItem.TIMELINE to Res.string.flipbook,
)

val studioPanels: Set<DockItem> get() = panelTitles.keys

@Composable
fun studioPanelLabels(): Map<DockItem, String> {
    val labels = mutableMapOf<DockItem, String>()
    for ((panel, title) in panelTitles) labels[panel] = stringResource(title)
    return labels
}

@Composable
internal fun StudioIntegerSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    update: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(112.dp), fontSize = 13.sp, color = RevoTheme.colors.text)
        RevoSlider(
            value, { update(it.roundToInt().toFloat()) }, Modifier.weight(1f).padding(end = 12.dp), range,
        )
        Text("${value.roundToInt()}$unit", Modifier.width(54.dp), fontSize = 12.sp, color = RevoTheme.colors.text)
    }
}
