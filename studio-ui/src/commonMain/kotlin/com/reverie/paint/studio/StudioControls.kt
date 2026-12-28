// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
        StudioTool.EncloseFill -> vectorResource(Res.drawable.ic_enclose_fill)
        StudioTool.LinearGradient -> vectorResource(Res.drawable.ic_gradient)
        StudioTool.RadialGradient -> Icons.Rounded.BlurCircular
        StudioTool.Picker -> vectorResource(Res.drawable.ic_picker)
        StudioTool.Line -> vectorResource(Res.drawable.ic_line)
        StudioTool.Rectangle -> vectorResource(Res.drawable.ic_rect)
        StudioTool.Ellipse -> vectorResource(Res.drawable.ic_ellipse)
        StudioTool.RoundedRectangle -> vectorResource(Res.drawable.ic_rect)
        StudioTool.RegularPolygon -> vectorResource(Res.drawable.ic_triangle)
        StudioTool.Star -> vectorResource(Res.drawable.ic_star)
        StudioTool.Select -> vectorResource(Res.drawable.ic_select_rect)
        StudioTool.SelectEllipse -> vectorResource(Res.drawable.ic_select_ellipse)
        StudioTool.SelectPolygon -> vectorResource(Res.drawable.ic_select_polygon)
        StudioTool.Lasso -> vectorResource(Res.drawable.ic_lasso)
        StudioTool.MagicWand -> vectorResource(Res.drawable.ic_magicwand)
        StudioTool.SelectSimilar -> vectorResource(Res.drawable.ic_select_similar)
        StudioTool.Move -> Icons.Rounded.OpenWith
        StudioTool.Hand -> vectorResource(Res.drawable.ic_hand)
        StudioTool.Zoom -> vectorResource(Res.drawable.ic_zoom_in)
        StudioTool.Measure -> vectorResource(Res.drawable.ic_ruler)
        StudioTool.Liquify -> vectorResource(Res.drawable.ic_liquify)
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

@Composable
fun StudioSliders(state: StudioState, flow: RailFlow, includeColor: Boolean = false) {
    val sliders = state.appearance.panels
    val orientation = if (flow.vertical) Orientation.Vertical else Orientation.Horizontal
    val owner = state.tool
    val preview = state.toolPreview
    val liquify = owner == StudioTool.Liquify
    val shape = owner.shapeType != null
    DisposableEffect(preview, owner) {
        onDispose { if (preview.pinned) preview.release() }
    }
    val limits = state.brushLimits
    val maximum = state.brushMaximum(limits)
    val scale = remember(limits, shape, maximum) {
        if (shape) BrushSizeScale(1.0, 100.0) else BrushSizeScale(limits.minimum, maximum)
    }
    val size = if (shape) state.shapeOptions.strokeWidth else state.diameter
    val diameter: @Composable (Modifier) -> Unit = { modifier ->
        key(owner) {
            RevoQuickSlider(
                if (liquify) state.liquify.position else scale.fraction(size.toDouble()),
                {
                    if (owner == state.tool) {
                        if (liquify) state.liquify = state.liquify.adjusted(it)
                        else if (shape) {
                            state.shapeOptions = state.shapeOptions.copy(strokeWidth = scale.size(it).toFloat())
                        } else state.diameter = scale.size(it).toFloat()
                        preview.show(size = true, pinned = true)
                    }
                },
                stringResource(if (shape) Res.string.shape_stroke_width else Res.string.brush_size),
                when {
                    liquify -> state.liquify.sizeText
                    shape -> state.shapeWidthText
                    else -> state.diameterText
                }, modifier = modifier, orientation = orientation, tooltip = {},
                style = sliders.sliderStyle.revo(), tapered = true,
                onInteractionEnd = { _, _ -> if (owner == state.tool && preview.size) preview.release() },
            )
        }
    }
    val opacity: @Composable (Modifier) -> Unit = { modifier ->
        key(owner) {
            val value = if (liquify) state.liquify.strength else state.toolOpacity.toFloat()
            RevoQuickSlider(
                value, {
                    if (owner == state.tool) {
                        if (liquify) state.liquify = state.liquify.copy(strength = it.coerceAtLeast(.05f))
                        else {
                            state.updateToolOpacity(owner, it.toDouble())
                            preview.show(size = false, pinned = true)
                        }
                    }
                },
                stringResource(if (liquify) Res.string.liquify_strength else Res.string.opacity),
                "${(value * 100).roundToInt()}%", modifier = modifier, orientation = orientation,
                style = sliders.sliderStyle.revo(), tooltip = {},
                onInteractionEnd = { _, _ -> if (owner == state.tool && !preview.size) preview.release() },
            )
        }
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
