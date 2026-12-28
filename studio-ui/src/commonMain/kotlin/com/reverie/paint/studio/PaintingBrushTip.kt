// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import kotlin.math.roundToInt

private fun BrushValue<Int>.asSlider() = BrushValue(value.toDouble()) { change(it.roundToInt()) }

@Composable
fun PaintingBrushTip(
    filename: String,
    tipName: String?,
    custom: Boolean,
    mask: BrushValue<Int>,
    shape: BrushValue<Int>,
    spikes: BrushValue<Int>,
    fade: BrushValue<Double>,
    softness: BrushValue<Double>,
    density: BrushValue<Double>,
    randomness: BrushValue<Double>,
    antialias: BrushValue<Boolean>,
    application: BrushValue<Int>,
    lightness: BrushValue<Double>,
    slider: BrushValueSlider,
    onAutomatic: () -> Unit,
    onOpenTipPicker: () -> Unit,
    thumbnail: @Composable () -> Unit,
    brushDefGate: String? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    lightnessCurve: @Composable () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val isAutoBrush = filename.isBlank()
    // 1. 笔尖类型与外形
    StudioGroupCard(stringResource(Res.string.brush_studio_tip_section_title)) {
        PaintingBrushGate(brushDefGate, textSub) {
            Column {
                RevoSegmentedBar(
                    count = 2,
                    selectedIndex = if (isAutoBrush) 0 else 1,
                    onSelect = { idx ->
                        if (idx == 0) {
                            onAutomatic()
                        } else if (isAutoBrush) {
                            onOpenTipPicker()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .height(36.dp),
                    trackColor = colors.panelHi,
                    pillColor = colors.accent,
                    trackCornerRadius = RevoTheme.corners.md,
                    pillCornerRadius = RevoTheme.corners.sm,
                    trackPadding = 3.dp,
                ) { idx, isActive ->
                    val labelRes = if (idx == 0) {
                        Res.string.brush_studio_prop_auto_vector
                    } else {
                        Res.string.brush_studio_tip_library_title
                    }
                    Text(
                        text = stringResource(labelRes),
                        color = if (isActive) colors.onAccent else textSub,
                        fontSize = 12.sp,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                StudioInnerDivider()

                if (isAutoBrush) {
                    StudioSegmentedRow(
                        label = stringResource(Res.string.brush_studio_tip_mask_type),
                        options = listOf(
                            0 to stringResource(Res.string.brush_studio_tip_mask_default),
                            1 to stringResource(Res.string.brush_studio_tip_mask_gauss),
                            2 to stringResource(Res.string.brush_studio_tip_mask_soft),
                        ),
                        selected = mask.value,
                        textMain = textMain,
                        textSub = textSub,
                        onSelect = mask.change,
                    )

                    RevoSegmentedBar(
                        count = 2,
                        selectedIndex = if (shape.value == 0) 0 else 1,
                        onSelect = shape.change,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .height(34.dp),
                        trackColor = colors.panelHi,
                        pillColor = colors.accent,
                        trackCornerRadius = RevoTheme.corners.md,
                        pillCornerRadius = RevoTheme.corners.sm,
                        trackPadding = 3.dp,
                    ) { idx, isActive ->
                        val shapeRes = if (idx == 0) Res.string.brush_studio_tip_round
                        else Res.string.brush_studio_tip_square
                        Text(
                            text = stringResource(shapeRes),
                            color = if (isActive) colors.onAccent else textSub,
                            fontSize = 12.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }

                    slider(stringResource(Res.string.brush_studio_tip_spikes), spikes.asSlider(), 2.0, 20.0, "")
                    slider(stringResource(Res.string.brush_studio_tip_fade), fade, 0.0, 1.0, "%")
                    slider(stringResource(Res.string.brush_studio_tip_softness), softness, .1, 1.0, "%")
                    Text(
                        text = stringResource(Res.string.brush_studio_tip_softness_hint),
                        color = textSub,
                        fontSize = 10.5.sp,
                        modifier = Modifier.padding(top = 1.dp, bottom = 2.dp),
                    )
                    slider(stringResource(Res.string.brush_studio_tip_density), density, 0.0, 1.0, "%")
                    slider(stringResource(Res.string.brush_studio_tip_randomness), randomness, 0.0, 1.0, "%")

                    StudioInnerDivider()

                    StudioSwitchItem(
                        label = stringResource(Res.string.brush_studio_tip_antialias_enable),
                        checked = antialias.value,
                        textMain = textMain,
                        onCheckedChange = antialias.change,
                    )
                } else {
                    // 图片笔尖选择行 + 应用模式
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                .background(colors.panelHi)
                                .clickable(interactionSource = null, indication = null, onClick = onOpenTipPicker)
                                .padding(3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BrushAssetCheckerboard(
                                Modifier.fillMaxSize().clip(RevoSmoothCornerShape(RevoTheme.corners.sm)),
                            )
                            thumbnail()
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                tipName ?: stringResource(Res.string.brush_studio_tip_default),
                                color = textMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (custom) {
                                    stringResource(Res.string.brush_studio_tip_custom_tag)
                                } else {
                                    stringResource(Res.string.brush_studio_tip_builtin_tag)
                                },
                                color = textSub,
                                fontSize = 11.sp,
                            )
                        }

                        val browseInteraction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .pressScale(browseInteraction, pressedScale = 0.94f)
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                                .background(colors.panelHi)
                                .clickable(interactionSource = browseInteraction, indication = null) {
                                    onOpenTipPicker()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                stringResource(Res.string.brush_studio_tip_browse),
                                color = textMain, fontSize = 11.5.sp,
                            )
                        }
                    }

                    StudioInnerDivider()

                    val appOptions = listOf(
                        0 to Res.string.brush_studio_tip_app_alphamask,
                        1 to Res.string.brush_studio_tip_app_imagestamp,
                        2 to Res.string.brush_studio_tip_app_lightness,
                        3 to Res.string.brush_studio_tip_app_gradient,
                    )
                    Text(
                        text = stringResource(Res.string.brush_studio_tip_application),
                        color = textMain,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                    )
                    appOptions.chunked(2).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            row.forEach { (id, res) ->
                                val sel = application.value == id
                                val optInteraction = remember(id) { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .pressScale(optInteraction, pressedScale = 0.96f)
                                        .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                                        .background(if (sel) colors.accent.copy(alpha = 0.16f) else colors.panelHi)
                                        .clickable(interactionSource = optInteraction, indication = null) {
                                            application.change(id)
                                        }
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(res),
                                        color = if (sel) colors.accent else textSub,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    slider(stringResource(Res.string.brush_studio_lightness_strength), lightness, 0.0, 1.0, "%")

                    lightnessCurve()
                }
            }
        }
    }
}

@Composable
fun PaintingBrushTipGeometry(
    ratio: BrushValue<Double>,
    angle: BrushValue<Double>,
    tipShape: Int,
    rotation: BrushValue<Double>,
    jitter: BrushValue<Double>,
    flipX: BrushValue<Boolean>,
    flipY: BrushValue<Boolean>,
    slider: BrushValueSlider,
    brushDefGate: String? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    extras: @Composable () -> Unit = {},
) {
    PaintingBrushGeometry(
        angle.value.toFloat(), ratio.value.toFloat(), tipShape, { angle.change(it.toDouble()) },
    ) {
        slider(stringResource(Res.string.brush_studio_geo_aspect_ratio), ratio, .05, 1.0, "%")
        PaintingBrushGate(brushDefGate, textSub) {
            slider(stringResource(Res.string.brush_studio_geo_base_angle), angle, 0.0, 360.0, "°")
        }
        slider(stringResource(Res.string.brush_studio_geo_offset_angle), rotation, 0.0, 360.0, "°")
        slider(stringResource(Res.string.brush_studio_geo_angle_jitter), jitter, 0.0, 1.0, "%")
        extras()
        PaintingBrushTipFlips(flipX, flipY, textMain)
    }
}

@Composable
internal fun PaintingBrushTipFlips(
    flipX: BrushValue<Boolean>,
    flipY: BrushValue<Boolean>,
    textMain: Color = RevoTheme.colors.text,
) {
    StudioInnerDivider()
    StudioSwitchItem(
        stringResource(Res.string.brush_studio_tip_flip_x), flipX.value, textMain,
        onCheckedChange = flipX.change,
    )
    StudioSwitchItem(
        stringResource(Res.string.brush_studio_tip_flip_y), flipY.value, textMain,
        onCheckedChange = flipY.change,
    )
}

@Composable
fun PaintingBrushSharpness(
    sharpness: BrushValue<Double>, softness: BrushValue<Int>, slider: BrushValueSlider,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_sharpness_section)) {
        slider(stringResource(Res.string.brush_studio_engine_sharpness), sharpness, 0.0, 1.0, "%")
        slider(
            stringResource(Res.string.brush_studio_sharpness_softness),
            BrushValue(softness.value / 100.0) { softness.change((it * 100).roundToInt()) }, 0.0, 1.0, "%",
        )
    }
}

/** Quick properties use the same values as the full workbench. Some paintops have no editable shape. */
@Composable
fun PaintingBrushTipProperties(
    spacing: BrushValue<Double>,
    ratio: BrushValue<Double>?,
    angle: BrushValue<Double>,
    rotation: BrushValue<Double>?,
    sharpness: BrushValue<Double>?,
    scatter: BrushValue<Double>?,
    fade: BrushValue<Double>?,
    spacingRange: ClosedFloatingPointRange<Double> = .02..2.5,
    slider: BrushValueSlider,
) {
    BrushSectionCard(stringResource(Res.string.brush_group_geometry)) {
        slider(
            stringResource(Res.string.brush_param_spacing), spacing, spacingRange.start, spacingRange.endInclusive, "%",
        )
        if (ratio != null) slider(stringResource(Res.string.brush_param_ratio), ratio, .05, 1.0, "%")
        slider(stringResource(Res.string.brush_param_angle), angle, 0.0, 360.0, "°")
        if (rotation != null) slider(stringResource(Res.string.brush_param_rotation), rotation, 0.0, 360.0, "°")
        if (sharpness != null) slider(stringResource(Res.string.brush_param_sharpness), sharpness, 0.0, 1.0, "%")
    }
    if (scatter != null || fade != null) {
        BrushSectionCard(stringResource(Res.string.brush_group_dynamics)) {
            if (scatter != null) slider(stringResource(Res.string.brush_param_scatter), scatter, 0.0, 1.0, "%")
            if (fade != null) slider(stringResource(Res.string.brush_param_fade), fade, 0.0, 1.0, "%")
        }
    }
}
