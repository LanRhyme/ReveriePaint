/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import com.reverie.paint.studio.StudioSegmentedRow
import com.reverie.paint.studio.StudioSwitchItem
import com.reverie.paint.studio.PaintingBrushDynamics
import com.reverie.paint.studio.BRUSH_BLEND_IDS
import com.reverie.paint.studio.PaintingBrushBasics
import com.reverie.paint.studio.PaintingBrushBlendSettings
import com.reverie.paint.studio.PaintingBrushStrokeAssistance
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.studio.PaintingBrushTipPicker
import com.reverie.paint.studio.BrushValue
import com.reverie.paint.studio.PaintingBrushTip
import com.reverie.paint.studio.PaintingBrushTipGeometry
import com.reverie.paint.studio.PaintingBrushSharpness
import com.reverie.paint.studio.StudioGroupCard
import com.reverie.paint.studio.StudioInnerDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.painting.panels.BrushSmoothingSettings
import com.reverie.paint.core.brushstore.BrushCompositeIds
import com.reverie.paint.core.brushstore.ControlId
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

// ==========================================
// Tab 1: 通用混合 (General & Blend Mode)
// ==========================================
@Composable
internal fun GeneralTabContent(
    vm: PaintViewModel,
    textMain: Color,
    textSub: Color,
) {
    val colors = RevoTheme.colors

    // 1. 核心笔刷参数 (Size / Opacity / Flow)
    PaintingBrushBasics(
        vm.brushSize, vm.brushOpacity, vm.brushFlow,
        vm.brushMinSizeLimit.coerceAtLeast(0.5), vm.effectiveBrushMaxSize,
        { vm.updateBrushSize(it) }, { vm.updateBrushOpacity(it) }, { vm.updateBrushFlow(it) },
    ) { label, value, min, max, percent, change ->
        ModernParamSlider(
            label, value, min, max, if (percent) ParamUnit.PERCENT else ParamUnit.PIXEL,
            valuePillBg = colors.panelHi, labelFontSize = 13.sp, onChange = change,
        )
    }

    // 2. 混合模式、独立橡皮与绘制模式 (Wash / Build-up)
    val canonicalOp = BrushCompositeIds.canonical(vm.brushCompositeOp)
    val hasSharedEntry = remember(canonicalOp) { BRUSH_BLEND_IDS.any { it.first == canonicalOp } }
    PaintingBrushBlendSettings(
        composite = if (hasSharedEntry) canonicalOp else vm.brushCompositeOp,
        eraser = vm.brushEraserMode,
        eraserTool = vm.currentToolId == "eraser",
        changeComposite = { vm.updateBrushCompositeOp(it) },
        changeEraser = { vm.updateBrushEraserMode(it) },
        textMain = textMain,
        textSub = textSub,
        inputGuard = { TextInputGuard(vm) },
    ) {
        val paintingModeGate = studioGateReason(vm, ControlId.PAINTING_MODE)
        StudioGated(paintingModeGate, textSub) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StudioSegmentedRow(
                    label = stringResource(R.string.brush_studio_painting_mode),
                    options = listOf(
                        2 to stringResource(R.string.brush_studio_painting_wash),
                        1 to stringResource(R.string.brush_studio_painting_buildup),
                    ),
                    selected = if (vm.brushMaskingEnabled) 2 else vm.brushPaintingMode,
                    enabled = !vm.brushMaskingEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onSelect = { vm.updateBrushPaintingMode(it) },
                )
                Text(
                    text = stringResource(
                        if (vm.brushMaskingEnabled) {
                            R.string.brush_studio_painting_masking_locked
                        } else {
                            R.string.brush_studio_painting_mode_desc
                        },
                    ),
                    color = textSub,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
            }
        }
    }

    // 3. 笔触辅助 (防抖平滑 / 收尖)
    val id = vm.inputBrushId
    val useGlobal = id == null || vm.brushInputProfiles[id]?.smoothing == null
    PaintingBrushStrokeAssistance(
        streamline = if (useGlobal) vm.brushStreamline else null,
        taper = vm.brushTaper,
        changeStreamline = { vm.updateBrushStreamline(it) },
        changeTaper = { vm.updateBrushTaper(it) },
        smoothing = { if (id != null) BrushSmoothingSettings(vm, id) },
    ) { name, value, change ->
        StudioSliderItem(
            name, value, 0.0, 1.0, isPercent = true, textMain = textMain, textSub = textSub, onChange = change,
        )
    }
}

// ==========================================
// Tab 2: 笔尖外形与几何 (Tip & Geometry)
// ==========================================
@Composable
internal fun TipTabContent(
    vm: PaintViewModel,
    allTips: List<BrushTipItem>,
    onOpenTipPicker: () -> Unit,
    cardBg: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
) {
    val current = remember(vm.brushTipAsset, allTips) { allTips.firstOrNull { it.filename == vm.brushTipAsset } }
    val brushDefGate = studioGateReason(vm, ControlId.ANGLE)
    PaintingBrushTip(
        vm.brushTipAsset, current?.name, current?.isCustom == true,
        BrushValue(vm.brushTipMaskType, vm::updateBrushTipMaskType),
        BrushValue(vm.brushTipShape, vm::updateBrushTipShape),
        BrushValue(vm.brushSpikes, vm::updateBrushSpikes),
        BrushValue(vm.brushFade, vm::updateBrushFade),
        BrushValue(vm.brushSoftness, vm::updateBrushSoftness),
        BrushValue(vm.brushTipDensity, vm::updateBrushTipDensity),
        BrushValue(vm.brushTipRandomness, vm::updateBrushTipRandomness),
        BrushValue(vm.brushAntiAliasing != 0) { vm.updateBrushAntiAliasing(if (it) 1 else 0) },
        BrushValue(vm.brushApplication, vm::updateBrushApplication),
        BrushValue(vm.brushLightnessStrength, vm::updateBrushLightnessStrength),
        androidValueSlider, { vm.updateBrushTipAsset("") }, onOpenTipPicker,
        { TipThumb(vm.brushTipAsset, current?.name) }, brushDefGate, textMain, textSub,
    ) {
        BrushDynamicCurveEditor(
            config = vm.getBrushDynamicOption("LightnessStrength"),
            onConfigChange = { vm.updateBrushDynamicOption(it) },
            cardBg = cardBg,
            borderCol = borderCol,
            textMain = textMain,
            textSub = textSub,
            liveInput = vm.scratchpadLiveInput,
            title = stringResource(R.string.brush_studio_dyn_lightness),
        )
    }
    PaintingBrushTipGeometry(
        BrushValue(vm.brushRatio, vm::updateBrushRatio),
        BrushValue(vm.brushAngle, vm::updateBrushAngle),
        if (vm.brushTipAsset.isBlank()) vm.brushTipShape else 0,
        BrushValue(vm.brushRotation, vm::updateBrushRotation),
        BrushValue(vm.brushJitterAngle, vm::updateBrushJitterAngle),
        BrushValue(vm.brushRandomFlipX, vm::updateBrushRandomFlipX),
        BrushValue(vm.brushRandomFlipY, vm::updateBrushRandomFlipY),
        androidValueSlider, brushDefGate, textMain, textSub,
    )
    PaintingBrushSharpness(
        BrushValue(vm.brushSharpness, vm::updateBrushSharpness),
        BrushValue(vm.brushSharpnessSoftness, vm::updateBrushSharpnessSoftness),
        androidValueSlider,
    )
}

// ==========================================
// Tab 3: 描边散布 (Stroke & Scatter)
// ==========================================
@Composable
internal fun StrokeTabContent(
    vm: PaintViewModel,
    textMain: Color,
    textSub: Color,
) {
    // 1. 间距与步进
    StudioGroupCard(stringResource(R.string.brush_studio_spacing_section)) {
        StudioGated(studioGateReason(vm, ControlId.SPACING), textSub) {
            Column {
                StudioSwitchItem(
                    label = stringResource(R.string.brush_studio_use_auto_spacing),
                    checked = vm.brushUseAutoSpacing,
                    textMain = textMain,
                ) { vm.updateBrushUseAutoSpacing(it) }

                val spacingMax = if (vm.brushUseAutoSpacing) 3.0 else 2.5
                val spacingMin = if (vm.brushUseAutoSpacing) 0.05 else 0.02
                StudioSliderItem(
                    label = stringResource(
                        if (vm.brushUseAutoSpacing) {
                            R.string.brush_studio_auto_spacing_coeff
                        } else {
                            R.string.brush_studio_dynamics_spacing
                        },
                    ),
                    value = vm.brushSpacing.coerceIn(spacingMin, spacingMax),
                    min = spacingMin,
                    max = spacingMax,
                    isPercent = true,
                    textMain = textMain,
                    textSub = textSub,
                ) { vm.updateBrushSpacing(it) }

                StudioSwitchItem(
                    label = stringResource(R.string.brush_studio_isotropic_spacing),
                    checked = vm.brushIsotropicSpacing,
                    textMain = textMain,
                ) { vm.updateBrushIsotropicSpacing(it) }
            }
        }
    }

    // 2. 散布与随机抖动
    StudioGroupCard(stringResource(R.string.brush_studio_dynamics_spacing_scatter)) {
        StudioSliderItem(
            label = stringResource(R.string.brush_studio_dynamics_scatter),
            value = vm.brushScatter,
            min = 0.0,
            max = 1.0,
            isPercent = true,
            textMain = textMain,
            textSub = textSub,
        ) { vm.updateBrushScatter(it) }

        StudioSegmentedRow(
            label = stringResource(R.string.brush_studio_scatter_axes),
            options = listOf(
                1 to stringResource(R.string.brush_studio_scatter_both),
                0 to stringResource(R.string.brush_studio_scatter_normal),
            ),
            selected = if (vm.brushScatterBothAxes) 1 else 0,
            textMain = textMain,
            textSub = textSub,
            onSelect = { vm.updateBrushScatterBothAxes(it == 1) },
        )

        StudioInnerDivider()

        StudioSliderItem(
            label = stringResource(R.string.brush_studio_jitter_size),
            value = vm.brushJitterSize,
            min = 0.0,
            max = 1.0,
            isPercent = true,
            textMain = textMain,
            textSub = textSub,
        ) { vm.updateBrushJitterSize(it) }

        StudioSliderItem(
            label = stringResource(R.string.brush_studio_press_speed),
            value = vm.brushSpeedSize,
            min = 0.0,
            max = 1.0,
            isPercent = true,
            textMain = textMain,
            textSub = textSub,
        ) { vm.updateBrushSpeedSize(it) }
    }

    // 3. 喷枪模式
    StudioGroupCard(stringResource(R.string.brush_studio_dynamics_airbrush_mode)) {
        StudioSwitchItem(
            label = stringResource(R.string.brush_studio_dynamics_airbrush_enable),
            checked = vm.brushAirbrush,
            textMain = textMain,
        ) { vm.updateBrushAirbrush(it) }
        if (vm.brushAirbrush) {
            StudioSliderItem(
                label = stringResource(R.string.brush_studio_dynamics_airbrush_rate),
                value = vm.brushAirbrushRate,
                min = 10.0,
                max = 120.0,
                unit = stringResource(R.string.brush_studio_unit_dabs_per_sec),
                textMain = textMain,
                textSub = textSub,
            ) { vm.updateBrushAirbrushRate(it) }
        }
    }
}

// ==========================================
// Tab 4: 动态曲线 (Dynamic Curves)
// ==========================================
@Composable
internal fun DynamicsTabContent(
    vm: PaintViewModel,
    cardBg: Color,
    borderCol: Color,
    textMain: Color,
    textSub: Color,
) {
    val colors = RevoTheme.colors
    // 1. 全局压感校准
    StudioGroupCard(stringResource(R.string.brush_studio_pressure_calibration)) {
        StudioSwitchItem(
            label = stringResource(R.string.brush_studio_press_enable),
            checked = vm.brushPressureEnabled,
            textMain = textMain,
        ) { vm.updateBrushPressureEnabled(it) }

        Text(
            text = stringResource(R.string.brush_studio_pressure_calibration_desc),
            color = textSub,
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )

        if (vm.brushPressureEnabled) {
            val curves = listOf(
                0 to R.string.brush_studio_press_linear,
                1 to R.string.brush_studio_press_soft,
                2 to R.string.brush_studio_press_hard,
                3 to R.string.brush_studio_press_scurve,
            )
            curves.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    row.forEach { (idx, curveRes) ->
                        val sel = vm.brushPressureCurve == idx
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .pressScale(interaction)
                                .clip(Theme.cornerShape(10.dp))
                                .background(if (sel) colors.accent.copy(alpha = 0.16f) else colors.panelHi)
                                .clickable(interactionSource = interaction, indication = null) {
                                    vm.updateBrushPressureCurve(idx)
                                }
                                .padding(vertical = 9.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(curveRes),
                                color = if (sel) colors.accent else textSub,
                                fontSize = 11.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    PaintingBrushDynamics(
        followDirection = {
            StudioSwitchItem(
                label = stringResource(R.string.brush_studio_geo_auto_rotate),
                checked = vm.brushFollowDirection,
                textMain = textMain,
            ) { vm.updateBrushFollowDirection(it) }
        },
    ) { key, title ->
        val reason = when (key) {
            "Spacing" -> studioGateReason(vm, ControlId.CURVE_SPACING)
            "Softness" -> studioGateReason(vm, ControlId.CURVE_SOFTNESS)
                ?: if (vm.brushTipAsset.isNotBlank()) stringResource(R.string.brush_gate_auto_tip_only) else null
            else -> null
        }
        StudioGated(reason, textSub) {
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
    }
}

// ==========================================
// 笔尖素材选择弹窗 (BrushTipPickerModal)
// ==========================================
@Composable
internal fun BrushTipPickerModal(
    allTips: List<BrushTipItem>,
    currentAsset: String,
    onSelectTip: (String) -> Unit,
    onImportTip: () -> Unit,
    onDismiss: () -> Unit,
    textMain: Color,
    textSub: Color,
    automatic: Boolean = false,
) {
    PaintingBrushTipPicker(
        allTips, currentAsset, onSelectTip, onDismiss, automatic, onImportTip, textMain, textSub,
    ) { TipThumb(it.filename, it.name) }
}
