/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.ControlId
import com.reverie.paint.core.brushstore.PaintOpIds
import com.reverie.paint.core.brushstore.TextureModes
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoTheme

internal val androidValueSlider: BrushValueSlider = { title, binding, min, max, unit ->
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
        PaintingMaskTip(
            vm.brushMaskingTipAsset, maskTip?.name,
            BrushValue(vm.brushMaskingTipShape, vm::updateBrushMaskingTipShape),
            BrushValue(vm.brushMaskingCompositeOp, vm::updateBrushMaskingCompositeOp),
            onOpenMaskingTipPicker, textMain, textSub,
        ) { TipThumb(vm.brushMaskingTipAsset, maskTip?.name) }
        PaintingMaskParameters(
            vm.brushMaskingTipAsset.isBlank(),
            BrushValue(vm.brushMaskingSizeRatio, vm::updateBrushMaskingSizeRatio),
            BrushValue(vm.brushMaskingSpacing, vm::updateBrushMaskingSpacing),
            BrushValue(vm.brushMaskingAngle, vm::updateBrushMaskingAngle),
            BrushValue(vm.brushMaskingScatter, vm::updateBrushMaskingScatter),
            BrushValue(vm.brushMaskingSoftness, vm::updateBrushMaskingSoftness),
            BrushValue(vm.brushMaskingScatterBothAxes, vm::updateBrushMaskingScatterBothAxes),
            BrushValue(vm.brushMaskingFlipX, vm::updateBrushMaskingFlipX),
            BrushValue(vm.brushMaskingFlipY, vm::updateBrushMaskingFlipY),
            androidValueSlider, textMain, textSub,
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
    PaintingBrushThumbnail(
        preset?.name, rememberPresetThumb(preset)?.asImageBitmap(), onImportThumbnail,
    )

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
    PaintingBrushSizeLimits(
        minimum = BrushValue(vm.brushMinSizeLimit, vm::updateBrushMinSizeLimit),
        maximum = BrushValue(
            if (vm.isInfiniteCanvas) vm.effectiveBrushMaxSize else vm.brushMaxSizeLimit,
            vm::updateBrushMaxSizeLimit,
        ),
        ceiling = 1000.0,
        canEditMaximum = !vm.brushSizeScalesWithCanvas,
        note = {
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
        },
    ) { title, binding, min, max, enabled ->
        StudioSliderItem(
            title, binding.value, min, max, unit = "px", textMain = textMain, textSub = textSub,
            enabled = enabled, onChange = binding.change,
        )
    }

    // 4. 预设生命周期管理
    PaintingBrushOperations(preset?.isBuiltIn == true, onDuplicate, onRename, onReset, onDelete)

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
