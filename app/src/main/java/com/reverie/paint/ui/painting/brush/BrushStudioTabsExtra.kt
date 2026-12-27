/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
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
    PaintingColorDynamics(
        header = {
            val primary = runCatching { Color(android.graphics.Color.parseColor(vm.brushColor)) }
            val secondary = runCatching { Color(android.graphics.Color.parseColor(vm.brushSecondaryColor)) }
            PaintingBrushColorSource(
                BrushValue(vm.brushColorSourceType, vm::updateBrushColorSourceType),
                primary.getOrDefault(Color.Black), secondary.getOrDefault(Color.White),
                BrushValue(vm.brushSecondaryMix, vm::updateBrushSecondaryMix),
                BrushValue(vm.brushPressureColorMix, vm::updateBrushPressureColorMix),
                androidValueSlider, textMain, textSub,
            )
        },
    ) { key, title ->
        val value = when (key) {
            "Darken" -> BrushValue(vm.brushDarken, vm::updateBrushDarken)
            "h" -> BrushValue(vm.brushHueJitter, vm::updateBrushHueJitter)
            "s" -> BrushValue(vm.brushSatJitter, vm::updateBrushSatJitter)
            "v" -> BrushValue(vm.brushValJitter, vm::updateBrushValJitter)
            else -> null
        }
        if (value != null) PaintingBrushColorStrength(key, value, androidValueSlider)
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
        patternName = curPattern?.displayName(),
        customPattern = curPattern?.isCustom == true,
        thumbnail = {
            CheckerboardBackground(Modifier.fillMaxSize().clip(PaintCornerShape(RevoTheme.corners.sm)))
            PatternThumb(vm.brushTexturePattern, curPattern?.displayName())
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
        if (PaintOpIds.canonical(vm.brushPaintOpId) == PaintOpIds.COLOR_SMUDGE) PaintingMaskSmudgeHint(textSub)
    }

    if (vm.brushMaskingEnabled) {
        PaintingMaskTip(
            vm.brushMaskingTipAsset, maskTip?.displayName(),
            BrushValue(vm.brushMaskingTipShape, vm::updateBrushMaskingTipShape),
            BrushValue(vm.brushMaskingCompositeOp, vm::updateBrushMaskingCompositeOp),
            onOpenMaskingTipPicker, textMain, textSub,
        ) { TipThumb(vm.brushMaskingTipAsset, maskTip?.displayName()) }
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
    // 1. 预设图标
    PaintingBrushThumbnail(
        preset?.name, rememberPresetThumb(preset)?.asImageBitmap(), onImportThumbnail,
    )

    // 2. Krita 引擎切换与精度
    StudioGroupCard(stringResource(R.string.brush_studio_engine_title)) {
        // MyPaint 笔刷（.myb）没有 Krita XML、引擎不可替换：切换入口强制锁定
        PaintingBrushEngine(
            current = PaintOpIds.canonical(vm.brushPaintOpId),
            gateReason = studioGateReason(vm, ControlId.PAINTOP_ID),
            textMain = textMain,
            textSub = textSub,
        ) { vm.updateBrushPaintOpId(it) }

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
}
