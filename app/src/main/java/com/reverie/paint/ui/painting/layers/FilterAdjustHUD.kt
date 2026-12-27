/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import com.reverie.paint.model.AdjustmentConfigCodec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingFilterDock
import com.reverie.paint.studio.PaintingFilterTopBar
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.panels.NumericValueInputDialog
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi

import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale
import kotlin.math.roundToInt
import top.reverienook.revo.ui.glassBorder

data class FilterSession(
    val indices: List<Int>,
    val filterId: Int,
    val filterName: String,
)

internal data class FilterParamDef(
    val id: Int,
    val name: String,
    val range: ClosedFloatingPointRange<Float>,
    val unit: String,
    val getter: (FilterAdjustState) -> Float,
    val setter: (FilterAdjustState, Float) -> Unit,
    val format: (Float) -> String = {
        if (unit.isNotEmpty()) "${it.roundToInt()}$unit" else "${it.roundToInt()}"
    },
    @StringRes val nameRes: Int = 0,
)

internal fun filterParamDefinitions(filterId: Int): List<FilterParamDef> {
    return when (filterId) {
        0, 35 -> listOf(
            FilterParamDef(0, "", -180f..180f, "°", { it.hue }, { st, v -> st.hue = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}°" }, R.string.filter_param_hue),
            FilterParamDef(1, "", 0f..2f, "", { it.sat }, { st, v -> st.sat = v }, { String.format(Locale.US, "%.2f", it) }, R.string.filter_param_sat),
            FilterParamDef(2, "", 0f..2f, "", { it.bright }, { st, v -> st.bright = v }, { String.format(Locale.US, "%.2f", it) }, R.string.filter_param_bright),
            FilterParamDef(3, "", 0f..2f, "", { it.contrast }, { st, v -> st.contrast = v }, { String.format(Locale.US, "%.2f", it) }, R.string.filter_param_contrast),
        )
        1 -> listOf(
            FilterParamDef(0, "", -100f..100f, "", { it.cr }, { st, v -> st.cr = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}" }, R.string.filter_param_cr),
            FilterParamDef(1, "", -100f..100f, "", { it.mg }, { st, v -> st.mg = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}" }, R.string.filter_param_mg),
            FilterParamDef(2, "", -100f..100f, "", { it.yb }, { st, v -> st.yb = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}" }, R.string.filter_param_yb),
        )
        2 -> listOf(
            FilterParamDef(0, "", 1f..100f, "px", { it.blurRadius }, { st, v -> st.blurRadius = v }, nameRes = R.string.filter_param_blur_radius),
        )
        3 -> listOf(
            FilterParamDef(0, "", 0f..360f, "°", { it.motionAngle }, { st, v -> st.motionAngle = v }, nameRes = R.string.filter_param_motion_angle),
            FilterParamDef(1, "", 1f..100f, "px", { it.motionDist }, { st, v -> st.motionDist = v }, nameRes = R.string.filter_param_motion_dist),
        )
        4 -> listOf(
            FilterParamDef(0, "", 0.1f..5f, "", { it.sharpenAmt }, { st, v -> st.sharpenAmt = v }, { String.format(Locale.US, "%.1f", it) }, R.string.filter_param_sharpen_amt),
        )
        5 -> listOf(
            FilterParamDef(0, "", 2f..80f, "px", { it.mosaicSize }, { st, v -> st.mosaicSize = v }, nameRes = R.string.filter_param_mosaic_size),
        )
        6 -> listOf(
            FilterParamDef(0, "", 0f..100f, "%", { it.invertAmt }, { st, v -> st.invertAmt = v }, nameRes = R.string.filter_param_invert_amt),
        )
        7 -> listOf(
            FilterParamDef(0, "", 0f..255f, "", { it.lineartThresh }, { st, v -> st.lineartThresh = v }, nameRes = R.string.filter_param_lineart_thresh),
        )
        8 -> listOf(
            FilterParamDef(0, "", 0.5f..5f, "", { it.sobelStrength }, { st, v -> st.sobelStrength = v }, { String.format(Locale.US, "%.1f", it) }, R.string.filter_param_sobel_strength),
        )
        9 -> listOf(
            FilterParamDef(0, "", 0.5f..10f, "", { it.embossDepth }, { st, v -> st.embossDepth = v }, { String.format(Locale.US, "%.1f", it) }, R.string.filter_param_emboss_depth),
            FilterParamDef(1, "", 0f..360f, "°", { it.embossAngle }, { st, v -> st.embossAngle = v }, nameRes = R.string.filter_param_emboss_angle),
        )
        10 -> listOf(
            FilterParamDef(0, "", 1f..100f, "%", { it.noiseAmt }, { st, v -> st.noiseAmt = v }, nameRes = R.string.filter_param_noise_amt),
        )
        11 -> listOf(
            FilterParamDef(0, "", 1f..50f, "px", { it.glitchOffset }, { st, v -> st.glitchOffset = v }, nameRes = R.string.filter_param_glitch_offset),
        )
        12 -> listOf(
            FilterParamDef(0, "", 0f..100f, "%", { it.desaturateAmt }, { st, v -> st.desaturateAmt = v }, nameRes = R.string.filter_param_desaturate_amt),
        )
        14 -> listOf(
            FilterParamDef(0, "", 0f..254f, "", { it.levelBlack }, { st, v -> st.levelBlack = v }, nameRes = R.string.filter_param_level_black),
            FilterParamDef(1, "", 1f..255f, "", { it.levelWhite }, { st, v -> st.levelWhite = v }, nameRes = R.string.filter_param_level_white),
            FilterParamDef(2, "", 0.1f..3f, "", { it.levelGamma }, { st, v -> st.levelGamma = v }, { String.format(Locale.US, "%.2f", it) }, R.string.filter_param_level_gamma),
        )
        15 -> listOf(
            FilterParamDef(0, "", -100f..100f, "", { it.tempVal }, { st, v -> st.tempVal = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}" }, R.string.filter_param_temp),
            FilterParamDef(1, "", -100f..100f, "", { it.tintVal }, { st, v -> st.tintVal = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}" }, R.string.filter_param_tint),
        )
        16 -> listOf(
            FilterParamDef(0, "", 1f..255f, "", { it.thresholdVal }, { st, v -> st.thresholdVal = v }, nameRes = R.string.filter_param_threshold),
        )
        17 -> listOf(
            FilterParamDef(0, "", 2f..32f, "", { it.posterizeLevels }, { st, v -> st.posterizeLevels = v }, nameRes = R.string.filter_param_posterize_levels),
        )
        18 -> listOf(
            FilterParamDef(0, "", 0.1f..3f, "", { it.bloomIntensity }, { st, v -> st.bloomIntensity = v }, { String.format(Locale.US, "%.1f", it) }, R.string.filter_param_bloom_intensity),
            FilterParamDef(1, "", 1f..60f, "px", { it.bloomRadius }, { st, v -> st.bloomRadius = v }, nameRes = R.string.filter_param_bloom_radius),
            FilterParamDef(2, "", 0f..255f, "", { it.bloomThresh }, { st, v -> st.bloomThresh = v }, nameRes = R.string.filter_param_bloom_thresh),
        )
        19 -> listOf(
            FilterParamDef(0, "", 1f..40f, "px", { it.shadowRadius }, { st, v -> st.shadowRadius = v }, nameRes = R.string.filter_param_shadow_radius),
            FilterParamDef(1, "", 0f..50f, "px", { it.shadowDist }, { st, v -> st.shadowDist = v }, nameRes = R.string.filter_param_shadow_dist),
            FilterParamDef(2, "", 0f..360f, "°", { it.shadowAngle }, { st, v -> st.shadowAngle = v }, nameRes = R.string.filter_param_shadow_angle),
            FilterParamDef(3, "", 0f..1f, "%", { it.shadowOpacity }, { st, v -> st.shadowOpacity = v }, { "${(it * 100).roundToInt()}%" }, R.string.filter_param_shadow_opacity),
        )
        21 -> listOf(
            FilterParamDef(0, "", 1f..8f, "px", { it.oilRadius }, { st, v -> st.oilRadius = v }, nameRes = R.string.filter_param_oil_radius),
        )
        22 -> listOf(
            FilterParamDef(0, "", 1f..50f, "", { it.radialBlurAmt }, { st, v -> st.radialBlurAmt = v }, nameRes = R.string.filter_param_radial_blur_amt),
        )
        23 -> listOf(
            FilterParamDef(0, "", 4f..24f, "px", { it.halftoneDotSize }, { st, v -> st.halftoneDotSize = v }, nameRes = R.string.filter_param_halftone_size),
        )
        24 -> listOf(
            FilterParamDef(0, "", -3f..3f, "EV", { it.exposureVal }, { st, v -> st.exposureVal = v }, { String.format(Locale.US, "%+.1f EV", it) }, R.string.filter_param_exposure),
            FilterParamDef(1, "", 0.2f..3f, "", { it.exposureGamma }, { st, v -> st.exposureGamma = v }, { String.format(Locale.US, "%.2f", it) }, R.string.filter_param_gamma),
        )
        25 -> listOf(
            FilterParamDef(0, "", 0.5f..5f, "", { it.edgeGlowStrength }, { st, v -> st.edgeGlowStrength = v }, { String.format(Locale.US, "%.1f", it) }, R.string.filter_param_edge_glow_strength),
            FilterParamDef(1, "", 1f..30f, "px", { it.edgeGlowRadius }, { st, v -> st.edgeGlowRadius = v }, nameRes = R.string.filter_param_edge_glow_radius),
        )
        26 -> listOf(
            FilterParamDef(0, "", 1f..50f, "px", { it.defocusRadius }, { st, v -> st.defocusRadius = v }, nameRes = R.string.filter_param_defocus_radius),
        )
        27 -> listOf(
            FilterParamDef(0, "", 0f..100f, "%", { it.shadowBoost }, { st, v -> st.shadowBoost = v }, nameRes = R.string.filter_param_shadow_boost),
            FilterParamDef(1, "", 0f..100f, "%", { it.highlightReduce }, { st, v -> st.highlightReduce = v }, nameRes = R.string.filter_param_highlight_reduce),
        )
        28 -> listOf(
            FilterParamDef(0, "", -100f..100f, "%", { it.vibranceAmt }, { st, v -> st.vibranceAmt = v }, { "${if (it >= 0) "+${it.roundToInt()}" else "${it.roundToInt()}"}%" }, R.string.filter_param_vibrance),
        )
        29 -> listOf(
            FilterParamDef(0, "", 0f..100f, "%", { it.colorToAlphaTol }, { st, v -> st.colorToAlphaTol = v }, nameRes = R.string.filter_param_color_to_alpha_tol),
            FilterParamDef(1, "", 0f..50f, "", { it.colorToAlphaSmooth }, { st, v -> st.colorToAlphaSmooth = v }, nameRes = R.string.filter_param_color_to_alpha_smooth),
        )
        31 -> listOf(
            FilterParamDef(0, "", 1f..30f, "px", { it.rippleAmp }, { st, v -> st.rippleAmp = v }, nameRes = R.string.filter_param_ripple_amp),
            FilterParamDef(1, "", 1f..50f, "", { it.rippleFreq }, { st, v -> st.rippleFreq = v }, nameRes = R.string.filter_param_ripple_freq),
        )
        32 -> listOf(
            FilterParamDef(0, "", -360f..360f, "°", { it.twirlAngle }, { st, v -> st.twirlAngle = v }, nameRes = R.string.filter_param_twirl_angle),
            FilterParamDef(1, "", 20f..400f, "px", { it.twirlRadius }, { st, v -> st.twirlRadius = v }, nameRes = R.string.filter_param_twirl_radius),
        )
        33 -> listOf(
            FilterParamDef(0, "", 1f..15f, "px", { it.surfaceBlurRadius }, { st, v -> st.surfaceBlurRadius = v }, nameRes = R.string.filter_param_surface_blur_radius),
            FilterParamDef(1, "", 5f..80f, "", { it.surfaceBlurThresh }, { st, v -> st.surfaceBlurThresh = v }, nameRes = R.string.filter_param_surface_blur_thresh),
        )
        34 -> listOf(
            FilterParamDef(0, "", 2f..12f, "px", { it.scanlineSpacing }, { st, v -> st.scanlineSpacing = v }, nameRes = R.string.filter_param_scanline_spacing),
            FilterParamDef(1, "", 0f..100f, "%", { it.scanlineIntensity }, { st, v -> st.scanlineIntensity = v }, nameRes = R.string.filter_param_scanline_intensity),
        )
        else -> emptyList()
    }
}

/**
 * 获取当前滤镜当前参数的展示文案与归一化进度 (0f..1f)
 */
internal fun getMainParamInfo(filterId: Int, st: FilterAdjustState, paramIndex: Int = 0): Pair<String, Float> {
    if (filterId == 13 || filterId == 30 || filterId == 20) return "" to 0.5f

    val defs = filterParamDefinitions(filterId)
    if (defs.isEmpty()) return "" to 0.5f
    val p = defs.getOrElse(paramIndex) { defs[0] }
    val cur = p.getter(st)
    val span = maxOf(0.001f, p.range.endInclusive - p.range.start)
    val progress = ((cur - p.range.start) / span).coerceIn(0f, 1f)
    return p.format(cur) to progress
}

/**
 * 根据画布滑动增量修改当前参数
 */
internal fun applyMainParamDelta(filterId: Int, st: FilterAdjustState, deltaRatio: Float, paramIndex: Int = 0) {
    val defs = filterParamDefinitions(filterId)
    if (defs.isEmpty()) return
    val p = defs.getOrElse(paramIndex) { defs[0] }
    val cur = p.getter(st)
    val span = p.range.endInclusive - p.range.start
    val next = (cur + deltaRatio * span).coerceIn(p.range)
    p.setter(st, next)
}

/**
 * 判断是否含有多参数或复杂编辑器（可展开抽屉）
 */
internal fun hasExpandableControls(filterId: Int): Boolean {
    if (filterId == 13 || filterId == 30) return true
    if (filterId == 7 || filterId == 8 || filterId == 9 || filterId == 20 || filterId == 25 || filterId == 29) return true
    return filterParamDefinitions(filterId).size > 1
}

/**
 * 顶部微型悬浮药丸条 (Top Pill HUD)
 *
 * 交互增强:
 * - 进度条升级为可滑动轨道: 直接在顶部条上滑动/点按可进行 0%~100% 全量程快速调整;
 * - 画布区域左右滑动仍然为基于全屏宽度的低灵敏度精细调整;
 * - 点击数值文本可弹出精准数值输入框。
 */
@Composable
internal fun FilterTopPillHUD(
    filterName: String,
    filterId: Int,
    st: FilterAdjustState,
    isHoldingCompare: Boolean,
    onHoldingCompareChange: (Boolean) -> Unit,
    activeParamIndex: Int = 0,
    onParamValueChange: ((Float) -> Unit)? = null,
    vm: PaintViewModel? = null,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.92f,
) {
    val (valText, progress) = getMainParamInfo(filterId, st, activeParamIndex)
    val pillShape = CircleShape
    val activeParamDef = filterParamDefinitions(filterId).getOrNull(activeParamIndex)
    val activeParamName = activeParamDef?.let { if (it.nameRes != 0) stringResource(it.nameRes) else it.name }
    val isSlidable = filterId != 13 && filterId != 30 && filterId != 20 && activeParamDef != null

    var showNumericInput by remember { mutableStateOf(false) }

    if (showNumericInput && activeParamDef != null && onParamValueChange != null) {
        NumericValueInputDialog(
            label = activeParamName ?: filterName,
            currentValue = activeParamDef.getter(st),
            min = activeParamDef.range.start,
            max = activeParamDef.range.endInclusive,
            unitSuffix = activeParamDef.unit,
            onValueConfirmed = { confirmed ->
                onParamValueChange(confirmed)
                showNumericInput = false
            },
            onDismiss = { showNumericInput = false },
        )
    }

    Box(
        modifier = modifier
            .then(if (vm != null) Modifier.reportUiSlot(vm, UiPanelSlot.TOP_HUD_TOAST) else Modifier)
            .clip(pillShape)
            .then(
                if (vm?.blurBackground != false && hazeState != null) {
                    Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(opacity))
                } else {
                    Modifier.background(Morandi.panelHi.copy(alpha = opacity))
                }
            )
            .glassBorder(pillShape)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        PaintingFilterTopBar(
            title = if (activeParamName != null) "$filterName · $activeParamName" else filterName,
            value = if (isSlidable) valText else null,
            progress = progress,
            comparing = isHoldingCompare,
            onCompare = onHoldingCompareChange,
            onSlide = if (onParamValueChange == null || activeParamDef == null) null else ({ fraction ->
                val range = activeParamDef.range
                onParamValueChange(range.start + fraction * (range.endInclusive - range.start))
            }),
            onEdit = { showNumericInput = true },
        )
    }
}

@Composable
internal fun FilterTopPillHUD(
    controller: FilterSessionController,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.92f,
) {
    FilterTopPillHUD(
        filterName = controller.session.filterName,
        filterId = controller.session.filterId,
        st = controller.state,
        isHoldingCompare = controller.isHoldingCompare,
        onHoldingCompareChange = { controller.updateHoldingCompare(it) },
        activeParamIndex = controller.activeParamIndex,
        onParamValueChange = { controller.setParamValue(controller.activeParamIndex, it) },
        vm = controller.vm,
        modifier = modifier,
        hazeState = hazeState,
        opacity = opacity,
    )
}

/**
 * 底部自适应微型操作岛 (Bottom Dock)
 */
@Composable
internal fun FilterBottomDock(
    filterId: Int,
    st: FilterAdjustState,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    sendPreview: () -> Unit,
    sendCurvesPreview: () -> Unit,
    sendGradientMapPreview: () -> Unit,
    activeParamIndex: Int = 0,
    onSelectParam: (Int) -> Unit = {},
    onSetParamValue: (Int, Float) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
    vm: PaintViewModel? = null,
    sendDiscretePreview: () -> Unit = sendPreview,
) {
    val defs = remember(filterId) { filterParamDefinitions(filterId) }
    val hasMore = hasExpandableControls(filterId)
    val isSingle = defs.size == 1 && !hasMore
    var editingParamIndex by remember { mutableIntStateOf(-1) }
    val dockShape = Theme.cornerShape(20.dp)

    if (editingParamIndex in defs.indices) {
        val editP = defs[editingParamIndex]
        NumericValueInputDialog(
            label = if (editP.nameRes != 0) stringResource(editP.nameRes) else editP.name,
            currentValue = editP.getter(st),
            min = editP.range.start,
            max = editP.range.endInclusive,
            unitSuffix = editP.unit,
            onValueConfirmed = { confirmed ->
                onSetParamValue(editingParamIndex, confirmed)
                editingParamIndex = -1
            },
            onDismiss = { editingParamIndex = -1 }
        )
    }

    Box(
        modifier = modifier
            .clip(dockShape)
            .then(
                if (vm?.blurBackground != false && hazeState != null) {
                    Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(opacity))
                } else {
                    Modifier.background(Morandi.panelHi.copy(alpha = opacity))
                }
            )
            .glassBorder(dockShape)
            .padding(10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val parameter = defs.getOrNull(activeParamIndex)?.let {
            val name = if (it.nameRes != 0) stringResource(it.nameRes) else it.name
            "$name · ${it.format(it.getter(st))}"
        }
        PaintingFilterDock(
            filterId, parameter, onReset, onCancel, onApply,
            editSingle = if (isSingle) ({ editingParamIndex = 0 }) else null,
            controls = if (!hasMore) null else ({
                FilterAdjustControls(
                    st = st,
                    filterId = filterId,
                    activeParamIndex = activeParamIndex,
                    onSelectParam = onSelectParam,
                    onEditParamValue = { editingParamIndex = it },
                    sendPreview = sendPreview,
                    sendCurvesPreview = sendCurvesPreview,
                    sendGradientMapPreview = sendGradientMapPreview,
                    sendDiscretePreview = sendDiscretePreview,
                    vm = vm,
                )
            }),
        )
    }
}

@Composable
internal fun FilterBottomDock(
    controller: FilterSessionController,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
) {
    FilterBottomDock(
        filterId = controller.session.filterId,
        st = controller.state,
        onReset = { controller.reset() },
        onApply = { controller.commit() },
        onCancel = { controller.cancel() },
        sendPreview = { controller.sendPreview() },
        sendCurvesPreview = { controller.sendCurvesPreview() },
        sendGradientMapPreview = { controller.sendGradientMapPreview() },
        activeParamIndex = controller.activeParamIndex,
        onSelectParam = { controller.activeParamIndex = it },
        onSetParamValue = { idx, v -> controller.setParamValue(idx, v) },
        modifier = modifier,
        hazeState = hazeState,
        opacity = opacity,
        vm = controller.vm,
        sendDiscretePreview = { controller.sendPreview(force = true) },
    )
}

/** Stores editor parameters only, never the original layer indices or image data. */
internal class RecentFilter {
    var id: Int? = null
        private set
    private var saved: FilterAdjustState? = null

    fun save(type: Int, state: FilterAdjustState) {
        id = type
        saved = state
    }

    fun restore(target: FilterAdjustState) {
        val source = saved ?: return
        val type = id ?: return
        when (type) {
            13 -> source.curveChannels.forEach { (channel, points) ->
                target.curveChannels.getValue(channel).apply {
                    clear()
                    addAll(points)
                }
            }
            30 -> {
                target.customGradStops.clear()
                target.customGradStops.addAll(source.customGradStops.map { CustomGradStop(it.id, it.pos, it.color) })
                target.reverseGradient = source.reverseGradient
            }
            else -> adjustParamsOf(source, type)?.let {
                applyConfigToState(AdjustmentConfigCodec.Config(type, it.p1, it.p2, it.p3, it.p4, null), target)
            }
        }
        target.adjustmentLutSnapshot = source.adjustmentLutSnapshot
    }
}

internal class FilterSessionController(
    val session: FilterSession,
    val vm: PaintViewModel,
    val onDismiss: () -> Unit,
    val recent: RecentFilter,
    val reuse: Boolean = false,
) {
    val index = session.indices.firstOrNull() ?: vm.currentLayerIndex
    val isAdj = session.indices.size == 1 && index >= 0 && index in vm.layers.indices && vm.layers[index].nodeType == 3
    val savedJson = if (isAdj) vm.snapshotAdjustmentConfig(index) else ""
    val state = FilterAdjustState().apply {
        if (reuse) {
            recent.restore(this)
        } else if (isAdj && savedJson.isNotEmpty()) {
            AdjustmentConfigCodec.decodeJson(savedJson)?.let { cfg ->
                applyConfigToState(cfg, this)
            }
        }
    }
    var activeParamIndex by mutableIntStateOf(0)
    var isHoldingCompare by mutableStateOf(false)
        private set
    private var lastPushMs = 0L

    fun activeParamDefs(): List<FilterParamDef> = filterParamDefinitions(session.filterId)
    fun activeParamDef(): FilterParamDef? = activeParamDefs().getOrNull(activeParamIndex)

    fun init() {
        if (isAdj) {
            sendPreview(force = true)
        } else {
            vm.beginFilterPreview(session.indices)
            sendPreview()
        }
    }

    fun sendCurvesPreview() {
        if (!state.isPreview) return
        if (isHoldingCompare) {
            applyComparePreview()
            return
        }
        if (isAdj) {
            vm.previewAdjustmentConfig(index, 13, 0.0, 0.0, 0.0, 0.0, lut = state.buildAdjustmentCurvesLut())
            return
        }
        val lutMaster = calculateMonotoneCubicSplineLUT(state.curveChannels[0] ?: listOf(Offset(0f, 0f), Offset(255f, 255f)))
        val lutR = calculateMonotoneCubicSplineLUT(state.curveChannels[1] ?: listOf(Offset(0f, 0f), Offset(255f, 255f)))
        val lutG = calculateMonotoneCubicSplineLUT(state.curveChannels[2] ?: listOf(Offset(0f, 0f), Offset(255f, 255f)))
        val lutB = calculateMonotoneCubicSplineLUT(state.curveChannels[3] ?: listOf(Offset(0f, 0f), Offset(255f, 255f)))

        val finalR = ByteArray(256)
        val finalG = ByteArray(256)
        val finalB = ByteArray(256)
        for (i in 0..255) {
            val mVal = lutMaster[i].toInt() and 0xFF
            finalR[i] = lutR[mVal]
            finalG[i] = lutG[mVal]
            finalB[i] = lutB[mVal]
        }
        vm.applyCurvesLUTPreview(session.indices, finalR, finalG, finalB)
    }

    fun sendGradientMapPreview() {
        if (!state.isPreview) return
        if (isHoldingCompare) {
            applyComparePreview()
            return
        }
        if (isAdj) {
            vm.previewAdjustmentConfig(index, 30, 0.0, 0.0, 0.0, 0.0, lut = state.buildAdjustmentGradientLut())
            return
        }
        val lut = generateGradientLUTFromStops(state.customGradStops, state.reverseGradient)
        vm.applyGradientMapPreview(session.indices, lut)
    }

    private fun applyComparePreview() {
        if (isAdj) {
            vm.runCore {
                ReverieCoreBridge.setLayerVisible(index, false)
            }
        } else {
            // 普通图层: 利用 m_filterBackups 做原图写入与投影刷新
            vm.applyFilterPreview(session.indices, 0, 0.0, 1.0, 1.0, 1.0)
        }
    }

    fun sendPreview(force: Boolean = false) {
        if (!state.isPreview && !isAdj) return
        if (isHoldingCompare) {
            applyComparePreview()
            return
        }
        if (isAdj && !force) {
            val now = System.currentTimeMillis()
            if (now - lastPushMs < 35) return
            lastPushMs = now
        }
        when (session.filterId) {
            13 -> sendCurvesPreview()
            30 -> sendGradientMapPreview()
            else -> {
                if (isAdj) {
                    val ap = adjustParamsOf(state, session.filterId)
                    vm.previewAdjustmentConfig(
                        index, session.filterId,
                        ap?.p1 ?: 0.0, ap?.p2 ?: 0.0, ap?.p3 ?: 0.0, ap?.p4 ?: 0.0,
                    )
                } else {
                    dispatchFilterPreview(vm, session.indices, session.filterId, state)
                }
            }
        }
    }

    fun onSlideDelta(deltaRatio: Float) {
        applyMainParamDelta(session.filterId, state, deltaRatio, activeParamIndex)
        sendPreview()
    }

    fun setParamValue(paramIndex: Int, value: Float) {
        val defs = filterParamDefinitions(session.filterId)
        val p = defs.getOrNull(paramIndex) ?: return
        p.setter(state, value.coerceIn(p.range))
        sendPreview(force = true)
    }

    fun updateHoldingCompare(holding: Boolean) {
        if (isHoldingCompare != holding) {
            isHoldingCompare = holding
            if (isAdj && !holding) {
                vm.runCore {
                    ReverieCoreBridge.setLayerVisible(index, true)
                }
            }
            sendPreview(force = true)
        }
    }

    fun reset() {
        state.reset()
        sendPreview(force = true)
    }

    fun cancel() {
        if (isAdj) {
            vm.runCore {
                ReverieCoreBridge.setLayerVisible(index, true)
            }
            vm.restoreAdjustmentConfig(index, savedJson)
        } else {
            vm.cancelFilter(session.indices)
        }
        onDismiss()
    }

    fun commit() {
        if (isHoldingCompare) updateHoldingCompare(false)
        val isAdjNow = isAdj && index >= 0 && index in vm.layers.indices && vm.layers[index].nodeType == 3
        if (isAdjNow) {
            when (session.filterId) {
                13 -> vm.commitAdjustmentConfig(index, 13, 0.0, 0.0, 0.0, 0.0, lut = state.buildAdjustmentCurvesLut(), origConfigJson = savedJson)
                30 -> {
                    vm.commitAdjustmentConfig(index, 30, 0.0, 0.0, 0.0, 0.0, lut = state.buildAdjustmentGradientLut(), origConfigJson = savedJson)
                }
                else -> {
                    val ap = adjustParamsOf(state, session.filterId)
                    vm.commitAdjustmentConfig(
                        index, session.filterId,
                        ap?.p1 ?: 0.0, ap?.p2 ?: 0.0, ap?.p3 ?: 0.0, ap?.p4 ?: 0.0,
                        origConfigJson = savedJson,
                    )
                }
            }
        } else {
            vm.commitFilter(session.indices, session.filterName)
        }
        recent.save(session.filterId, state)
        onDismiss()
    }
}
