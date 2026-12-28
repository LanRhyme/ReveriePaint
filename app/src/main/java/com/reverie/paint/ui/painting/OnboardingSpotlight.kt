// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.dismissOnboarding
import com.reverie.paint.core.openMoreSettings
import com.reverie.paint.core.updateQuickSliderHeight
import com.reverie.paint.core.updateQuickSliderStyle
import com.reverie.paint.model.UiPanelOcclusionTracker
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.studio.PAINTING_ONBOARDING_STEPS
import com.reverie.paint.studio.PaintingOnboardingSpotlight
import com.reverie.paint.ui.theme.Morandi

private const val TOOL_RAIL_STABLE_MS = 120L
private const val TOOL_RAIL_TIMEOUT_MS = 750L

// 只看首步目标，避免其他浮窗的动画拖延引导。工具栏不可测时沿用原有的估算区域。
internal suspend fun awaitOnboardingToolRail(panels: UiPanelOcclusionTracker) {
    val previous = FloatArray(4)
    val current = FloatArray(4)
    val start = withFrameMillis { it }
    var stableSince = start
    while (true) {
        val now = withFrameMillis { it }
        if (now - start >= TOOL_RAIL_TIMEOUT_MS) return
        if (!panels.bounds(UiPanelSlot.TOOL_RAIL, current)) {
            previous.fill(0f)
        } else if (!current.contentEquals(previous)) {
            current.copyInto(previous)
            stableSince = now
        } else if (now - stableSince >= TOOL_RAIL_STABLE_MS) {
            return
        }
    }
}

/**
 * 沉浸式聚光灯新手引导 (Spotlight / Coach Marks)
 *
 * 采用统一的半透明暗色遮罩柔和高亮目标区域，自适应平板与手机屏幕尺寸：
 * - 平板宽屏：卡片横向并排贴近高亮目标；
 * - 手机窄屏：卡片纵向避让（置于高亮目标下方或上方），卡片尺寸与排版自动紧凑化，绝不遮挡高亮区。
 *
 * 包含 7 大核心步骤：
 * 1. 侧边工具栏与笔刷工坊 (ToolRail)
 * 2. 调节滑块与调色板 (SliderRail，直接支持在卡片内拖动微调滑块长度)
 * 3. 快捷面板与辅助视图 (AllToolsPanel 中的视图类型独立小窗：参考图、快捷笔刷、快捷颜色、快捷图层、快捷操作、OKLCH 调色)
 * 4. 顶栏导航与基础控制 (TopBar)
 * 5. 图层面板与进阶功能 (自动展开图层面板并根据实测 bounds 精准聚焦，详解特殊图层与常用操作)
 * 6. 画布高频手势速查 (中心双指/三指交互)
 * 7. 如何自定义专属工作区 (面板固定与自由平移、外观与布局自由悬浮模式、自定义工具栏)
 */
@Composable
fun OnboardingSpotlight(
    vm: PaintViewModel,
    onSetLayerPanelOpen: (Boolean) -> Unit,
    onSetMoreToolsOpen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!vm.onboardingActive) return

    val config = LocalConfiguration.current
    val step = vm.onboardingStep.coerceIn(0, PAINTING_ONBOARDING_STEPS - 1)
    fun syncPanels(index: Int) {
        onSetMoreToolsOpen(index == 2)
        if (index == 4) onSetLayerPanelOpen(true) else if (!vm.isLayerPanelPinned) onSetLayerPanelOpen(false)
    }
    LaunchedEffect(step) { syncPanels(step) }
    val target = remember(
        step, vm.panelOcclusion.version, vm.layerPanelMeasuredBounds, vm.viewToolsMeasuredBounds,
    ) {
        when (step) {
            0 -> vm.panelOcclusion.onboardingBounds(UiPanelSlot.TOOL_RAIL)
            1 -> vm.panelOcclusion.onboardingBounds(UiPanelSlot.SLIDER_RAIL)
            2 -> vm.viewToolsMeasuredBounds
            3, 6 -> vm.panelOcclusion.onboardingBounds(UiPanelSlot.TOP_BAR)
            4 -> vm.layerPanelMeasuredBounds
            else -> null
        }
    }
    PaintingOnboardingSpotlight(
        step = step,
        target = target,
        leftHand = vm.leftHandMode,
        layerCount = vm.layers.size,
        layerRowHeightDp = vm.layerRowHeightDp,
        sliderHeight = vm.quickSliderHeightDp,
        onSliderHeight = { vm.updateQuickSliderHeight(it) },
        sliderStyle = vm.quickSliderStyle,
        onSliderStyle = { vm.updateQuickSliderStyle(it) },
        onStep = {
            syncPanels(it)
            vm.onboardingStep = it
        },
        onDismiss = {
            onSetMoreToolsOpen(false)
            if (!vm.isLayerPanelPinned) onSetLayerPanelOpen(false)
            vm.dismissOnboarding(markCompleted = true)
        },
        onOpenLayout = { vm.openMoreSettings("LAYOUT") },
        modifier = modifier,
        desktop = false,
        screenDp = DpSize(config.screenWidthDp.dp, config.screenHeightDp.dp),
        smallDevice = config.smallestScreenWidthDp < 600,
        accent = Morandi.accent,
    )
}

private fun UiPanelOcclusionTracker.onboardingBounds(slot: UiPanelSlot): Rect? {
    val bounds = FloatArray(4)
    if (!this.bounds(slot, bounds)) return null
    return Rect(bounds[0], bounds[1], bounds[2], bounds[3])
}
