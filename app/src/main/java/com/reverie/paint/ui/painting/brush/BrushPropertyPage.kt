/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.brushstore.BrushCompositeIds
import com.reverie.paint.studio.BRUSH_BLEND_IDS
import com.reverie.paint.studio.BrushBlendModePickerDialog
import com.reverie.paint.studio.BrushBlendModeSelectorRow
import com.reverie.paint.studio.BrushSectionCard
import com.reverie.paint.studio.PaintingBrushBasicParameters
import com.reverie.paint.studio.PaintingBrushProperties
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Morandi

@Composable
fun BrushPropertyPage(
    vm: PaintViewModel,
    presetIndex: Int,
    onBack: () -> Unit,
    onReset: (BrushPresetInfo) -> Unit,
    onOpenStudio: () -> Unit = {},
) {
    val preset = vm.brushPresets.firstOrNull { it.index == presetIndex }
    var showBlendPicker by remember { mutableStateOf(false) }

    val canonicalOp = BrushCompositeIds.canonical(vm.brushCompositeOp)
    val hasBlendEntry = remember(canonicalOp) {
        BRUSH_BLEND_IDS.any { it.first == canonicalOp }
    }

    val scrollState = rememberScrollState(initial = vm.brushPropertyScrollValue)
    LaunchedEffect(scrollState) {
        androidx.compose.runtime.snapshotFlow { scrollState.value }
            .collect {
                vm.brushPropertyScrollValue = it
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            vm.brushPropertyScrollValue = scrollState.value
            vm.persistBrushPanelState()
        }
    }

    val context = LocalContext.current
    PaintingBrushProperties(
        name = preset?.name ?: stringResource(R.string.brush_studio_custom_brush),
        translatedName = preset?.name?.let { BrushPresetTranslations.getTranslatedDisplayName(context, it) },
        group = preset?.group?.let { brushCategoryDisplayName(it) } ?: stringResource(R.string.brush_tab_fav),
        builtIn = preset?.isBuiltIn == true,
        modified = preset != null && vm.isBrushModified(preset.id),
        thumbnail = rememberPresetThumb(preset)?.asImageBitmap(),
        onBack = onBack,
        onReset = { preset?.let(onReset) },
        onOpenStudio = onOpenStudio,
        scroll = scrollState,
        canReset = preset != null,
    ) {
        BrushSectionCard(title = stringResource(R.string.brush_group_basic)) {
            PaintingBrushBasicParameters(
                vm.brushSize, vm.brushOpacity, vm.brushFlow,
                vm.brushMinSizeLimit.coerceAtLeast(.5), vm.effectiveBrushMaxSize,
                { vm.updateBrushSize(it) }, { vm.updateBrushOpacity(it) }, { vm.updateBrushFlow(it) },
            ) { title, value, min, max, percent, change ->
                ModernParamSlider(
                    title, value, min, max, if (percent) ParamUnit.PERCENT else ParamUnit.PIXEL, onChange = change,
                )
            }
            BrushBlendModeSelectorRow(
                label = stringResource(R.string.brush_blend_mode),
                currentId = if (hasBlendEntry) canonicalOp else vm.brushCompositeOp,
                eraserModeActive = vm.brushEraserMode || vm.currentToolId == "eraser",
                pillBg = Morandi.panel,
                labelFontSize = 12.sp,
                onClick = { showBlendPicker = true },
            )
        }

        // Card 2: 笔尖几何
        BrushSectionCard(title = stringResource(R.string.brush_group_geometry)) {
            // 量程与引擎/Krita 对齐: 间距有 2% 下限且可 >100% (Krita setSpacing/autoSpacingCoeff),
            // 圆度 0 会让 MaskGenerator 的 effectiveSrcHeight 归零, 柔和度有效区间是 0.1..1.0
            ModernParamSlider(
                label = stringResource(R.string.brush_param_spacing),
                value = vm.brushSpacing,
                min = 0.02,
                max = 2.5,
                unit = ParamUnit.PERCENT,
            ) { vm.updateBrushSpacing(it) }

            ModernParamSlider(
                label = stringResource(R.string.brush_param_ratio),
                value = vm.brushRatio,
                min = 0.05,
                max = 1.0,
                unit = ParamUnit.PERCENT,
            ) { vm.updateBrushRatio(it) }

            ModernParamSlider(
                label = stringResource(R.string.brush_param_angle),
                value = vm.brushAngle,
                min = 0.0,
                max = 360.0,
                unit = ParamUnit.DEGREE,
            ) { vm.updateBrushAngle(it) }

            ModernParamSlider(
                label = stringResource(R.string.brush_param_rotation),
                value = vm.brushRotation,
                min = 0.0,
                max = 360.0,
                unit = ParamUnit.DEGREE,
            ) { vm.updateBrushRotation(it) }

            ModernParamSlider(
                label = stringResource(R.string.brush_param_sharpness),
                value = vm.brushSharpness,
                min = 0.0,
                max = 1.0,
                unit = ParamUnit.PERCENT,
            ) { vm.updateBrushSharpness(it) }
        }

        // Card 3: 动态表现
        BrushSectionCard(title = stringResource(R.string.brush_group_dynamics)) {
            ModernParamSlider(
                label = stringResource(R.string.brush_param_scatter),
                value = vm.brushScatter,
                min = 0.0,
                max = 1.0,
                unit = ParamUnit.PERCENT,
            ) { vm.updateBrushScatter(it) }

            ModernParamSlider(
                label = stringResource(R.string.brush_param_fade),
                value = vm.brushFade,
                min = 0.0,
                max = 1.0,
                unit = ParamUnit.PERCENT,
            ) { vm.updateBrushFade(it) }
        }
    }

    if (showBlendPicker) {
        BrushBlendModePickerDialog(
            currentId = vm.brushCompositeOp,
            onSelect = { vm.updateBrushCompositeOp(it) },
            onDismiss = { showBlendPicker = false },
            inputGuard = { TextInputGuard(vm) },
        )
    }
}

