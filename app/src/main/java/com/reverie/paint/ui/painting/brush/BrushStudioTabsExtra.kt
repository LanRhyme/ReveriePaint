/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.ControlId
import com.reverie.paint.core.brushstore.PaintOpIds
import com.reverie.paint.core.brushstore.TextureModes
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

private val androidValueSlider: BrushValueSlider = { title, binding, min, max, unit ->
    StudioSliderItem(
        title, binding.value.coerceIn(min, max), min, max, isPercent = unit == "%", unit = unit,
        textMain = RevoTheme.colors.text, textSub = RevoTheme.colors.subText, onChange = binding.change,
    )
}

// ==========================================
// Tab 5: 色彩与涂抹 (Color & Smudge)
// ==========================================
@Composable
internal fun ColorTabContent(
    vm: PaintViewModel,
    cardBg: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
) {
    var showColorSourcePicker by remember { mutableStateOf(false) }

    val colorSourceOptions = listOf(
        "plain" to R.string.brush_studio_color_src_plain,
        "gradient" to R.string.brush_studio_color_src_gradient,
        "uniform_random" to R.string.brush_studio_color_src_uniform,
        "total_random" to R.string.brush_studio_color_src_total,
        "pattern" to R.string.brush_studio_color_src_pattern,
        "pattern_locked" to R.string.brush_studio_color_src_locked,
    )
    val curColorSourceRes = colorSourceOptions.firstOrNull {
        it.first.equals(vm.brushColorSourceType, ignoreCase = true)
    }?.second ?: R.string.brush_studio_color_src_plain

    // 1. 色彩来源、混色与抖动
    PaintingColorDynamics(
        header = {
            StudioSelectorRow(
                label = stringResource(R.string.brush_studio_color_source),
                valueText = stringResource(curColorSourceRes),
                textMain = textMain,
                textSub = textSub,
                onClick = { showColorSourcePicker = true },
            )

            StudioInnerDivider()

            val primaryCol = runCatching { Color(android.graphics.Color.parseColor(vm.brushColor)) }.getOrDefault(Color.Black)
            val secCol = runCatching { Color(android.graphics.Color.parseColor(vm.brushSecondaryColor)) }.getOrDefault(Color.White)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.brush_studio_color_secondary_mix), color = textMain, fontSize = 13.sp)
                Box(
                    modifier = Modifier
                        .clip(PaintCornerShape(RevoTheme.corners.md))
                        .background(RevoTheme.colors.panelHi)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                        Box(Modifier.size(18.dp).clip(CircleShape).background(primaryCol))
                        Box(Modifier.size(18.dp).clip(CircleShape).background(secCol))
                    }
                }
            }
            StudioSliderItem(
                label = stringResource(R.string.brush_studio_color_secondary_mix),
                value = vm.brushSecondaryMix,
                min = 0.0,
                max = 1.0,
                isPercent = true,
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushSecondaryMix(it) }
            StudioSwitchItem(
                label = stringResource(R.string.brush_studio_color_pressure_mix),
                checked = vm.brushPressureColorMix,
                textMain = textMain,
            ) { vm.updateBrushPressureColorMix(it) }

            StudioInnerDivider()
        },
    ) { key, title ->
        when (key) {
            "Darken" -> StudioSliderItem(
                label = stringResource(R.string.brush_studio_color_darken),
                value = vm.brushDarken,
                min = 0.0,
                max = 1.0,
                isPercent = true,
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushDarken(it) }
            "h" -> StudioSliderItem(
                label = stringResource(R.string.brush_studio_color_hue_jitter),
                value = vm.brushHueJitter,
                min = 0.0,
                max = 1.0,
                isPercent = true,
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushHueJitter(it) }
            "s" -> StudioSliderItem(
                label = stringResource(R.string.brush_studio_color_sat_jitter),
                value = vm.brushSatJitter,
                min = 0.0,
                max = 1.0,
                isPercent = true,
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushSatJitter(it) }
            "v" -> StudioSliderItem(
                label = stringResource(R.string.brush_studio_color_val_jitter),
                value = vm.brushValJitter,
                min = 0.0,
                max = 1.0,
                isPercent = true,
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushValJitter(it) }
        }
        BrushDynamicCurveEditor(
            config = vm.getBrushDynamicOption(key),
            onConfigChange = { vm.updateBrushDynamicOption(it) },
            cardBg = cardBg,
            borderCol = borderCol,
            textMain = textMain,
            textSub = textSub,
            liveInput = vm.scratchpadLiveInput,
            title = title,
        )
    }

    // 2. ColorSmudge 混色涂抹引擎全量参数
    StudioGroupCard(stringResource(R.string.brush_studio_color_smudge_title)) {
        StudioGated(studioGateReason(vm, ControlId.SMUDGE_LENGTH), textSub) {
            PaintingSmudgeControls(
                smudgeMode = BrushValue(vm.brushSmudgeMode, vm::updateBrushSmudgeMode),
                smudgeSmearAlpha = BrushValue(vm.brushSmudgeSmearAlpha, vm::updateBrushSmudgeSmearAlpha),
                smudgeOverlayMode = BrushValue(vm.brushSmudgeOverlayMode, vm::updateBrushSmudgeOverlayMode),
                smudgeUseNewEngine = BrushValue(vm.brushSmudgeUseNewEngine, vm::updateBrushSmudgeUseNewEngine),
                smudgeLength = BrushValue(vm.brushSmudgeLength, vm::updateBrushSmudgeLength),
                colorRate = BrushValue(vm.brushColorRate, vm::updateBrushColorRate),
                smudgeRadius = BrushValue(vm.brushSmudgeRadius, vm::updateBrushSmudgeRadius),
                paintThickness = BrushValue(vm.brushPaintThickness, vm::updateBrushPaintThickness),
                paintThicknessMode = BrushValue(vm.brushPaintThicknessMode, vm::updateBrushPaintThicknessMode),
                slider = androidValueSlider,
            ) { key, label ->
                BrushDynamicCurveEditor(
                    config = vm.getBrushDynamicOption(key),
                    onConfigChange = { vm.updateBrushDynamicOption(it) },
                    cardBg = cardBg, borderCol = borderCol, textMain = textMain, textSub = textSub,
                    liveInput = vm.scratchpadLiveInput, title = label,
                )
            }
        }
    }

    if (showColorSourcePicker) {
        val opts = colorSourceOptions.map { (id, res) ->
            StudioPickerOption(id = id, label = stringResource(res), subtitle = id)
        }
        StudioOptionPickerDialog(
            title = stringResource(R.string.brush_studio_color_source),
            options = opts,
            selectedId = vm.brushColorSourceType,
            onSelect = { vm.updateBrushColorSourceType(it) },
            onDismiss = { showColorSourcePicker = false },
        )
    }
}

// ==========================================
// Tab 6: 纹理材质 (Texture & Pattern)
// ==========================================
@Composable
internal fun TextureTabContent(
    vm: PaintViewModel,
    allPatterns: List<PatternItem>,
    onOpenPatternPicker: () -> Unit,
) {
    val curPattern = remember(vm.brushTexturePattern, allPatterns) {
        allPatterns.firstOrNull { it.filename == vm.brushTexturePattern }
    }
    PaintingBrushTexture(
        textureEnabled = BrushValue(vm.brushTextureEnabled, vm::updateBrushTextureEnabled),
        textureMode = BrushValue(TextureModes.toInt(vm.brushTextureMode)) {
            vm.updateBrushTextureMode(TextureModes.nameOf(it))
        },
        textureScale = BrushValue(vm.brushTextureScale, vm::updateBrushTextureScale),
        textureStrength = BrushValue(vm.brushTextureStrength, vm::updateBrushTextureStrength),
        textureStrengthPressureMin = BrushValue(
            vm.brushTextureStrengthPressureMin, vm::updateBrushTextureStrengthPressureMin,
        ),
        textureInvert = BrushValue(vm.brushTextureInvert, vm::updateBrushTextureInvert),
        textureSoft = BrushValue(vm.brushTextureSoft, vm::updateBrushTextureSoft),
        textureBrightness = BrushValue(vm.brushTextureBrightness, vm::updateBrushTextureBrightness),
        textureContrast = BrushValue(vm.brushTextureContrast, vm::updateBrushTextureContrast),
        patternName = curPattern?.name,
        customPattern = curPattern?.isCustom == true,
        thumbnail = {
            CheckerboardBackground(Modifier.fillMaxSize().clip(PaintCornerShape(RevoTheme.corners.sm)))
            PatternThumb(vm.brushTexturePattern, curPattern?.name)
        },
        onOpenPatternPicker = onOpenPatternPicker,
        slider = androidValueSlider,
    )
}

// ==========================================
// Tab 7: 双重画笔 (Dual / Masking Brush)
// ==========================================
@Composable
internal fun MaskingTabContent(
    vm: PaintViewModel,
    allTips: List<BrushTipItem>,
    onOpenMaskingTipPicker: () -> Unit,
    textMain: Color,
    textSub: Color,
) {
    val maskTip = remember(vm.brushMaskingTipAsset, allTips) {
        allTips.firstOrNull { it.filename == vm.brushMaskingTipAsset }
    }
    PaintingMaskSwitch(vm.brushMaskingEnabled, { vm.updateBrushMaskingEnabled(it) }, textMain) {
        if (PaintOpIds.canonical(vm.brushPaintOpId) == PaintOpIds.COLOR_SMUDGE) {
            Text(
                text = stringResource(R.string.brush_studio_masking_smudge_hint),
                color = textSub,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    if (vm.brushMaskingEnabled) {
        StudioGroupCard(stringResource(R.string.brush_studio_masking_tip_section)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val previewInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(previewInteraction)
                        .clip(Theme.cornerShape(10.dp))
                        .background(RevoTheme.colors.panelHi)
                        .clickable(interactionSource = previewInteraction, indication = null) { onOpenMaskingTipPicker() }
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CheckerboardBackground(
                        modifier = Modifier.fillMaxSize().clip(PaintCornerShape(RevoTheme.corners.sm)),
                    )
                    if (maskTip?.bitmap != null) {
                        Image(bitmap = maskTip.bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize().padding(2.dp))
                    } else {
                        TipThumb(vm.brushMaskingTipAsset, maskTip?.name)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = maskTip?.name ?: stringResource(R.string.brush_studio_masking_tip_default),
                        color = textMain,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (vm.brushMaskingTipAsset.isNotBlank()) {
                            vm.brushMaskingTipAsset
                        } else {
                            stringResource(R.string.brush_studio_tip_preset_default)
                        },
                        color = textSub,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val chooseInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .pressScale(chooseInteraction)
                        .clip(PaintCornerShape(RevoTheme.corners.sm))
                        .background(RevoTheme.colors.panelHi)
                        .clickable(interactionSource = chooseInteraction, indication = null) { onOpenMaskingTipPicker() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(stringResource(R.string.brush_studio_masking_tip_choose), color = textMain, fontSize = 11.5.sp)
                }
            }

            if (vm.brushMaskingTipAsset.isBlank()) {
                StudioInnerDivider()
                StudioSegmentedRow(
                    label = stringResource(R.string.brush_studio_tip_section_title),
                    options = listOf(
                        0 to stringResource(R.string.brush_studio_tip_round),
                        1 to stringResource(R.string.brush_studio_tip_square),
                    ),
                    selected = vm.brushMaskingTipShape,
                    textMain = textMain,
                    textSub = textSub,
                    onSelect = { vm.updateBrushMaskingTipShape(it) },
                )
            }

            StudioInnerDivider()

            PaintingMaskBlend(BrushValue(vm.brushMaskingCompositeOp, vm::updateBrushMaskingCompositeOp))
        }

        PaintingMaskGeometry(
            maskingSizeRatio = BrushValue(vm.brushMaskingSizeRatio, vm::updateBrushMaskingSizeRatio),
            maskingSpacing = BrushValue(vm.brushMaskingSpacing, vm::updateBrushMaskingSpacing),
            maskingAngle = BrushValue(vm.brushMaskingAngle, vm::updateBrushMaskingAngle),
            maskingScatter = BrushValue(vm.brushMaskingScatter, vm::updateBrushMaskingScatter),
            slider = androidValueSlider,
            softness = {
                val isAutoMaskingTip = vm.brushMaskingTipAsset.isBlank()
                StudioGated(
                    if (isAutoMaskingTip) null else stringResource(R.string.brush_gate_auto_tip_only),
                    textSub,
                ) {
                    StudioSliderItem(
                        label = stringResource(
                            if (isAutoMaskingTip) R.string.brush_studio_masking_fade
                            else R.string.brush_studio_masking_softness,
                        ),
                        value = vm.brushMaskingSoftness,
                        min = 0.0,
                        max = 1.0,
                        isPercent = true,
                        textMain = textMain,
                        textSub = textSub,
                    ) { vm.updateBrushMaskingSoftness(it) }
                }
            },
            extras = {
                StudioSegmentedRow(
                    label = stringResource(R.string.brush_studio_scatter_axes),
                    options = listOf(
                        1 to stringResource(R.string.brush_studio_scatter_both),
                        0 to stringResource(R.string.brush_studio_scatter_normal),
                    ),
                    selected = if (vm.brushMaskingScatterBothAxes) 1 else 0,
                    textMain = textMain,
                    textSub = textSub,
                    onSelect = { vm.updateBrushMaskingScatterBothAxes(it == 1) },
                )

                StudioInnerDivider()

                StudioSwitchItem(
                    label = stringResource(R.string.brush_studio_tip_flip_x),
                    checked = vm.brushMaskingFlipX,
                    textMain = textMain,
                ) { vm.updateBrushMaskingFlipX(it) }
                StudioSwitchItem(
                    label = stringResource(R.string.brush_studio_tip_flip_y),
                    checked = vm.brushMaskingFlipY,
                    textMain = textMain,
                ) { vm.updateBrushMaskingFlipY(it) }
            },
        )
    }
}

// Tab 8: 预设与引擎 (Preset & Engine)
// ==========================================
@Composable
internal fun PresetTabContent(
    vm: PaintViewModel,
    presetIndex: Int,
    preset: BrushPresetInfo?,
    cardBg: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onExportGroup: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    onImportThumbnail: () -> Unit = {},
) {
    val colors = RevoTheme.colors
    var showEnginePicker by remember { mutableStateOf(false) }

    val engines = listOf(
        PaintOpIds.PAINTBRUSH to R.string.brush_studio_engine_pixel,
        PaintOpIds.COLOR_SMUDGE to R.string.brush_studio_engine_smudge,
        PaintOpIds.SPRAY to R.string.brush_studio_engine_spray,
        PaintOpIds.SKETCH to R.string.brush_studio_engine_sketch,
        PaintOpIds.HAIRY to R.string.brush_studio_engine_hairy,
        PaintOpIds.ROUND_MARKER to R.string.brush_studio_engine_marker,
        PaintOpIds.HATCHING to R.string.brush_studio_engine_hatching,
        PaintOpIds.CURVE to R.string.brush_studio_engine_curve,
        PaintOpIds.PARTICLE to R.string.brush_studio_engine_particle,
        PaintOpIds.GRID to R.string.brush_studio_engine_grid,
        PaintOpIds.EXPERIMENT to R.string.brush_studio_engine_experiment,
        PaintOpIds.TANGENT_NORMAL to R.string.brush_studio_engine_tangent,
        PaintOpIds.DEFORM to R.string.brush_studio_engine_deform,
        PaintOpIds.DUPLICATE to R.string.brush_studio_engine_duplicate,
        PaintOpIds.FILTER to R.string.brush_studio_engine_filter,
    )
    val canonicalOpId = PaintOpIds.canonical(vm.brushPaintOpId)
    val curEngineRes = engines.firstOrNull { it.first == canonicalOpId }?.second
        ?: R.string.brush_studio_engine_pixel

    // 1. 预设图标
    StudioGroupCard(stringResource(R.string.brush_studio_thumbnail_title)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val bmp = rememberPresetThumb(preset)
            val thumbInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .pressScale(thumbInteraction)
                    .clip(Theme.cornerShape(10.dp))
                    .background(colors.panelHi)
                    .clickable(interactionSource = thumbInteraction, indication = null) { onImportThumbnail() },
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = preset?.name,
                        modifier = Modifier.fillMaxSize().clip(Theme.cornerShape(10.dp)),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_brush),
                        contentDescription = null,
                        tint = textSub.copy(alpha = 0.5f),
                        modifier = Modifier.size(28.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_image),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.brush_studio_thumbnail_desc),
                    color = textSub,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                RevoTextButton(
                    onClick = onImportThumbnail,
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ) {
                    Text(stringResource(R.string.brush_studio_import_thumbnail), fontSize = 12.sp)
                }
            }
        }
    }

    // 2. Krita 引擎切换与精度
    StudioGroupCard(stringResource(R.string.brush_studio_engine_title)) {
        // MyPaint 笔刷（.myb）没有 Krita XML、引擎不可替换：切换入口强制锁定
        StudioGated(studioGateReason(vm, ControlId.PAINTOP_ID), textSub) {
            StudioSelectorRow(
                label = stringResource(R.string.brush_studio_engine_picker_title),
                valueText = stringResource(curEngineRes),
                textMain = textMain,
                textSub = textSub,
                onClick = { showEnginePicker = true },
            )
        }

        StudioInnerDivider()

        StudioGated(studioGateReason(vm, ControlId.PRECISION_LEVEL), textSub) {
            PaintingBrushPrecision(
                BrushValue(vm.brushPrecisionLevel, vm::updateBrushPrecisionLevel),
                BrushValue(vm.brushPrecisionAuto, vm::updateBrushPrecisionAuto),
            )
        }
    }

    // 3. 尺寸极限
    StudioGroupCard(stringResource(R.string.brush_studio_engine_limits)) {
        StudioSliderItem(
            label = stringResource(R.string.brush_studio_engine_min_size),
            value = vm.brushMinSizeLimit,
            min = 1.0,
            max = 50.0,
            unit = "px",
            textMain = textMain,
            textSub = textSub,
        ) { vm.updateBrushMinSizeLimit(it) }
        StudioSliderItem(
            label = stringResource(R.string.brush_studio_engine_max_size),
            value = if (vm.isInfiniteCanvas) vm.effectiveBrushMaxSize else vm.brushMaxSizeLimit,
            min = 50.0,
            max = 1000.0,
            unit = "px",
            textMain = textMain,
            textSub = textSub,
            enabled = !vm.brushSizeScalesWithCanvas,
        ) { vm.updateBrushMaxSizeLimit(it) }
        if (vm.brushSizeScalesWithCanvas) {
            Text(
                if (vm.isInfiniteCanvas) {
                    stringResource(R.string.infinite_brush_limit, vm.effectiveBrushMaxSize.toInt())
                } else {
                    stringResource(R.string.brush_studio_engine_max_size_by_canvas)
                },
                color = textSub.copy(alpha = 0.7f),
                fontSize = 10.sp,
            )
        }
    }

    // 4. 预设生命周期管理
    StudioGroupCard(stringResource(R.string.brush_studio_prop_ops)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RevoTextButton(onClick = onDuplicate, modifier = Modifier.weight(1f), contentColor = textMain) {
                Text(stringResource(R.string.brush_studio_prop_copy), fontSize = 12.sp)
            }
            if (preset?.isBuiltIn == true) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .background(colors.panelHi),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.brush_studio_prop_builtin_locked), color = textSub.copy(alpha = 0.5f), fontSize = 11.sp)
                }
            } else {
                RevoTextButton(onClick = onRename, modifier = Modifier.weight(1f), contentColor = textMain) {
                    Text(stringResource(R.string.brush_studio_prop_rename), fontSize = 12.sp)
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RevoTextButton(onClick = onReset, modifier = Modifier.weight(1f), contentColor = textMain) {
                Text(stringResource(R.string.brush_studio_prop_reset), fontSize = 12.sp)
            }
            if (preset?.isBuiltIn == true) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .background(colors.panelHi),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.brush_studio_prop_builtin_cannot_delete), color = textSub.copy(alpha = 0.5f), fontSize = 11.sp)
                }
            } else {
                RevoTextButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f),
                    containerColor = colors.error.copy(alpha = 0.15f),
                    contentColor = colors.error,
                ) {
                    Text(stringResource(R.string.brush_studio_prop_delete), fontSize = 12.sp)
                }
            }
        }
    }

    if (preset != null) {
        BrushMetadataCard(vm, preset, onExportGroup)
    }

    if (showEnginePicker) {
        val opts = engines.map { (id, res) ->
            StudioPickerOption(id = id, label = stringResource(res), subtitle = id)
        }
        StudioOptionPickerDialog(
            title = stringResource(R.string.brush_studio_engine_picker_title),
            options = opts,
            selectedId = canonicalOpId,
            onSelect = { vm.updateBrushPaintOpId(it) },
            onDismiss = { showEnginePicker = false },
        )
    }
}
