// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** The host supplies the preset picker and numeric editor. */
@Composable
fun PaintingGradientPanel(
    stops: List<GradientColorStop>,
    source: Int,
    onSource: (Int) -> Unit,
    type: Int,
    onType: (Int) -> Unit,
    reverse: Boolean,
    onReverse: (Boolean) -> Unit,
    repeat: Int,
    onRepeat: ((Int) -> Unit)?,
    blendMode: LayerMode,
    onBlendMode: (LayerMode) -> Unit,
    dither: Boolean,
    onDither: (Boolean) -> Unit,
    active: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    canFinish: Boolean = true,
    pinActions: Boolean = false,
    previewLabel: String = stringResource(Res.string.gradients_preview),
    confirmLabel: String = stringResource(Res.string.confirm),
    cancelLabel: String = stringResource(Res.string.cancel),
    maxPanelWidth: Dp = Dp.Infinity,
    opacitySlider: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    var rowWidth by remember { mutableStateOf(0.dp) }

    @Composable
    fun Actions() {
        PaintingToolActionButton(
            painterResource(Res.drawable.ic_check), confirmLabel,
            primary = true, enabled = canFinish, onClick = onConfirm,
        )
        PaintingToolActionButton(
            painterResource(Res.drawable.ic_x), cancelLabel,
            danger = true, enabled = canFinish, onClick = onCancel,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.onSizeChanged { rowWidth = with(density) { it.width.toDp() } },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GradientPreview(stops, previewLabel) { onSource(2) }
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) }, selected = source, onSelect = onSource,
                    items = listOf(
                        PaintingToolItem(
                            0, Res.drawable.ic_circle, stringResource(Res.string.gradient_dynamic_fg_trans),
                        ),
                        PaintingToolItem(1, Res.drawable.ic_palette, stringResource(Res.string.gradient_dynamic_fg_bg)),
                        PaintingToolItem(
                            2, Res.drawable.ic_sliders, stringResource(Res.string.gradient_custom_presets),
                        ),
                    ),
                )
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) }, selected = type, onSelect = onType,
                    items = listOf(
                        PaintingToolItem(
                            0, Res.drawable.ic_grad_linear, stringResource(Res.string.gradient_type_linear),
                        ),
                        PaintingToolItem(
                            1, Res.drawable.ic_grad_radial, stringResource(Res.string.gradient_type_radial),
                        ),
                        PaintingToolItem(2, Res.drawable.ic_grad_angle, stringResource(Res.string.gradient_type_angle)),
                        PaintingToolItem(
                            3, Res.drawable.ic_grad_symmetric, stringResource(Res.string.gradient_type_symmetric),
                        ),
                        PaintingToolItem(
                            4, Res.drawable.ic_grad_diamond, stringResource(Res.string.gradient_type_diamond),
                        ),
                    ),
                )
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_refresh), stringResource(Res.string.gradient_reverse),
                    Modifier.semantics { selected = reverse }, active = reverse, onClick = { onReverse(!reverse) },
                )
                PaintingToolActionButton(
                    painterResource(Res.drawable.ic_sliders),
                    stringResource(if (expanded) Res.string.selection_collapse else Res.string.selection_props),
                    active = expanded, onClick = { expanded = !expanded },
                )
                if (active && !pinActions) Actions()
            }
            if (active && pinActions) Actions()
        }
        if (expanded) {
            val width = if (rowWidth > 0.dp) Modifier.width(minOf(rowWidth.coerceAtLeast(260.dp), maxPanelWidth))
            else Modifier.widthIn(min = minOf(260.dp, maxPanelWidth), max = minOf(360.dp, maxPanelWidth))
            Column(
                width.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRepeat != null) RepeatDropdown(repeat, onRepeat)
                    GradientBlendDropdown(blendMode, onBlendMode)
                    PaintingToolFloatChip(stringResource(Res.string.gradient_dither), selected = dither) {
                        onDither(!dither)
                    }
                }
                opacitySlider()
            }
        }
    }
}

@Composable
private fun GradientBlendDropdown(blendMode: LayerMode, onSelect: (LayerMode) -> Unit) {
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) }, selected = blendMode, onSelect = onSelect,
        items = StudioGradient.blendModes.map { mode ->
            val (icon, title) = when (mode) {
                LayerMode.Normal -> Res.drawable.ic_blend_normal to Res.string.brush_studio_blend_normal
                LayerMode.Multiply -> Res.drawable.ic_blend_multiply to Res.string.brush_studio_blend_multiply
                LayerMode.Screen -> Res.drawable.ic_blend_screen to Res.string.brush_studio_blend_screen
                LayerMode.Overlay -> Res.drawable.ic_layers to Res.string.brush_studio_blend_overlay
                LayerMode.SoftLight -> Res.drawable.ic_blend_softlight to Res.string.brush_studio_blend_soft_light
                LayerMode.HardLight -> Res.drawable.ic_blend_hardlight to Res.string.brush_studio_blend_hard_light
                LayerMode.Dodge -> Res.drawable.ic_blend_dodge to Res.string.brush_studio_blend_dodge
                LayerMode.Burn -> Res.drawable.ic_blend_burn to Res.string.brush_studio_blend_burn
                else -> Res.drawable.ic_layers to mode.title
            }
            PaintingToolItem(mode, icon, stringResource(title))
        },
    )
}

@Composable
private fun RepeatDropdown(repeat: Int, onRepeat: (Int) -> Unit) {
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) }, selected = repeat, onSelect = onRepeat,
        items = listOf(
            PaintingToolItem(0, Res.drawable.ic_repeat_none, stringResource(Res.string.gradient_repeat_none)),
            PaintingToolItem(1, Res.drawable.ic_repeat_loop, stringResource(Res.string.gradient_repeat_loop)),
            PaintingToolItem(2, Res.drawable.ic_repeat_mirror, stringResource(Res.string.gradient_repeat_mirror)),
        ),
    )
}

@Composable
private fun GradientPreview(stops: List<GradientColorStop>, label: String, onClick: () -> Unit) {
    val preview = remember(stops) {
        val colors = if (stops.size >= 2) stops.map { it.position to Color(it.colorArgb) }.toTypedArray()
        else arrayOf(0f to Color.Black, 1f to Color.White)
        Brush.horizontalGradient(colorStops = colors)
    }
    val shape = RevoTheme.corners.smoothShape(8.dp)
    Box(
        Modifier.size(44.dp, 30.dp).clip(shape).background(preview).border(1.dp, RevoTheme.colors.panelHi, shape)
            .semantics { contentDescription = label }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick),
    )
}
