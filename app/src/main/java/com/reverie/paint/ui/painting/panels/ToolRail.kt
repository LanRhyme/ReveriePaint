/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.onSizeChanged
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.ui.theme.Theme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.reverie.paint.R
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import androidx.compose.foundation.horizontalScroll
import com.reverie.paint.model.GuideMode
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.liquidLean
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReVerticalSlider
import com.reverie.paint.ui.components.ReHorizontalSlider
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.systemHoverIcon
import com.reverie.paint.ui.theme.parseColor
import com.reverie.paint.core.*
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.ui.theme.Glass

@Composable
fun ToolRail(
    modifier: Modifier = Modifier,
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    tool: Tool,
    onTool: (Tool) -> Unit,
    moreToolsOpen: Boolean = false,
    onToggleMoreTools: () -> Unit = {},
    brushSize: Double,
    canvasScale: () -> Float = { 1f },
    onBrushSize: (Double, Boolean) -> Unit,
    opacity: Double,
    popupOpacity: Float = 1f,
    brushOpacity: Double,
    onOpacity: (Double, Boolean) -> Unit,
    brushColor: String,
    onOpenBrush: () -> Unit,
    onOpenColor: () -> Unit,
    onColorDropStart: ((Offset) -> Unit)? = null,
    onColorDropMove: ((Offset) -> Unit)? = null,
    onColorDropEnd: ((Offset) -> Unit)? = null,
    onColorDropCancel: (() -> Unit)? = null,
) {
    val mainTools = vm.pinnedTools
    val moreTools = Tool.entries.filter {
        it !in mainTools && it != Tool.SYMMETRY && it != Tool.PERSPECTIVE && it != Tool.PLUGIN
    }
    val groupedTools = ToolGroup.entries.map { g -> g to moreTools.filter { it.group == g } }
        .filter { it.second.isNotEmpty() }
        
    var showCustomizeDialog by remember { mutableStateOf(false) }

    var tooltipTool by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(tooltipTool) {
        if (tooltipTool != null) {
            delay(1500)
            tooltipTool = null
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val upperShape = if (vm.leftHandMode) {
        RoundedCornerShape(topStart = Theme.corner(16.dp), bottomStart = Theme.corner(16.dp))
    } else {
        RoundedCornerShape(topEnd = Theme.corner(16.dp), bottomEnd = Theme.corner(16.dp))
    }
    val lowerShape = if (vm.leftHandMode) {
        RoundedCornerShape(topStart = Theme.corner(16.dp))
    } else {
        RoundedCornerShape(topEnd = Theme.corner(16.dp))
    }

    BoxWithConstraints(modifier = modifier.systemHoverIcon(context).fillMaxHeight().width(36.dp)) {
        val totalHeightDp = maxHeight
        val density = LocalDensity.current
        val totalHeightPx = with(density) { totalHeightDp.toPx() }
        val spacerHeight = if (totalHeightDp < 520.dp) 8.dp else 48.dp

        // 检测上方工具栏是否被底部面板挤压消失 (可用高度不足以容纳两个工具按钮)
        val remainingHeightPx = totalHeightPx - vm.railSliderPanelHeightPx - with(density) { spacerHeight.toPx() }
        LaunchedEffect(remainingHeightPx, vm.toolbarSqueezedWarningDismissed, mainTools.size) {
            if (vm.railSliderPanelHeightPx > 0 && mainTools.isNotEmpty() && !vm.toolbarSqueezedWarningDismissed) {
                if (remainingHeightPx < with(density) { 72.dp.toPx() }) {
                    delay(300)
                    val curRemaining = totalHeightPx - vm.railSliderPanelHeightPx - with(density) { spacerHeight.toPx() }
                    if (curRemaining < with(density) { 72.dp.toPx() } && !vm.toolbarSqueezedWarningDismissed) {
                        vm.showToolbarSqueezedDialog = true
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Bottom
        ) {
            ToolButtonsContent(
                modifier = Modifier
                    .width(36.dp)
                    .weight(1f, fill = false),
                shape = upperShape,
                vm = vm,
                hazeState = hazeState,
                opacity = opacity,
                tool = tool,
                onTool = onTool,
                moreToolsOpen = moreToolsOpen,
                onToggleMoreTools = onToggleMoreTools,
                onOpenBrush = onOpenBrush,
                isHorizontal = false,
            )
            
            Spacer(Modifier.height(spacerHeight))
            
            SlidersPanelContent(
                modifier = Modifier.width(36.dp),
                shape = lowerShape,
                vm = vm,
                hazeState = hazeState,
                opacity = opacity,
                brushSize = brushSize,
                canvasScale = canvasScale,
                onBrushSize = onBrushSize,
                brushOpacity = brushOpacity,
                onOpacity = onOpacity,
                brushColor = brushColor,
                onOpenColor = onOpenColor,
                onColorDropStart = onColorDropStart,
                onColorDropMove = onColorDropMove,
                onColorDropEnd = onColorDropEnd,
                onColorDropCancel = onColorDropCancel,
                isHorizontal = false,
            )
        }
    }
}

/**
 * 独立的常用工具按钮容器 (支持纵向与横向)
 */
@Composable
fun ToolButtonsContent(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = Theme.cornerShape(16.dp),
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    opacity: Double = 1.0,
    tool: Tool,
    onTool: (Tool) -> Unit,
    moreToolsOpen: Boolean = false,
    onToggleMoreTools: () -> Unit = {},
    onOpenBrush: () -> Unit,
    isHorizontal: Boolean = false,
) {
    val mainTools = vm.pinnedTools
    val moreTools = Tool.entries.filter {
        it !in mainTools && it != Tool.SYMMETRY && it != Tool.PERSPECTIVE && it != Tool.PLUGIN
    }
    val pinnedPluginKeys = vm.pinnedPluginEntries
    val isPluginActiveInMore = tool == Tool.PLUGIN &&
        vm.activePluginToolKey != null &&
        vm.activePluginToolKey !in pinnedPluginKeys
    val isMoreToolsActive = moreToolsOpen || (tool != Tool.PLUGIN && tool in moreTools) || isPluginActiveInMore

    var tooltipTool by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(tooltipTool) {
        if (tooltipTool != null) {
            delay(1500)
            tooltipTool = null
        }
    }

    val scrollState = rememberScrollState()
    val canScrollBackward = scrollState.canScrollBackward
    val canScrollForward = scrollState.canScrollForward

    var showArrows by remember { mutableStateOf(false) }
    LaunchedEffect(scrollState.value, scrollState.maxValue, mainTools.size) {
        if (scrollState.maxValue > 0) {
            showArrows = true
            delay(2500)
            showArrows = false
        } else {
            showArrows = false
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "toolRailScrollHint")
    val bounceOffset by infiniteTransition.animateFloat(
        initialValue = -1.8f,
        targetValue = 1.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "bounceOffset",
    )
    val arrowAlphaAnim by animateFloatAsState(
        targetValue = if (showArrows) 0.95f else 0f,
        animationSpec = tween(350),
        label = "arrowAlpha",
    )
    val dotAlphaAnim by animateFloatAsState(
        targetValue = if (!showArrows) 0.75f else 0f,
        animationSpec = tween(350),
        label = "dotAlpha",
    )
    val backwardAlpha by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = tween(200),
        label = "backwardAlpha",
    )
    val forwardAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(200),
        label = "forwardAlpha",
    )

    Box(
        modifier = modifier
            // 工具栏按钮真实屏幕边界回写 ViewModel (CanvasTouchView 前缓冲 UI 避让用)
            .reportUiSlot(vm, UiPanelSlot.TOOL_RAIL)
            .clip(shape)
            .then(
                if (vm.blurBackground && hazeState != null) {
                    Modifier.hazeEffect(
                        state = hazeState,
                        style = Glass.barStyle(if (opacity >= 0.99) 0.90f else opacity.toFloat()),
                    )
                } else {
                    Modifier.background(Morandi.panel.copy(alpha = opacity.toFloat()))
                }
            )
            .glassBorder(shape),
    ) {
        if (isHorizontal) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 4.dp)
                    .horizontalScroll(scrollState),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                mainTools.forEach { t ->
                    val customIcon = vm.customToolIcons[t.id]
                    val toolName = t.annotatedName(vm)
                    val isLockedOut = vm.isCurrentLayerText && !t.isWindowOrGuideToggle && t != Tool.TEXT
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxHeight()) {
                        ReIconButton(
                            desc = toolName,
                            modifier = Modifier.fillMaxHeight().width(32.dp),
                            onTap = {
                                if (t.isWindowOrGuideToggle) {
                                    tooltipTool = null
                                    onTool(t)
                                } else if (isLockedOut) {
                                    tooltipTool = null
                                    onTool(t)
                                } else if (t in listOf(Tool.BRUSH, Tool.ERASER, Tool.SMUDGE) && tool == t) {
                                    tooltipTool = null
                                    // 再点一次当前绘制工具 = 打开笔刷面板, 顺手把工具态重推给引擎:
                                    // 引擎可能被临时橡皮快照/失败的预设加载改成了别的模式, 而 UI 仍
                                    // 认为它已选中, 这时点这个按钮只会开面板, 用户就永远切不过去
                                    vm.reassertToolMode()
                                    onOpenBrush()
                                } else if (tool == t) {
                                    tooltipTool = null
                                } else {
                                    tooltipTool = t
                                    onTool(t)
                                }
                            },
                            selected = when (t) {
                                Tool.MIXING_PALETTE -> vm.mixingPaletteOpen
                                Tool.REFERENCE -> vm.referenceWindowOpen
                                Tool.SHORTCUT -> vm.quickActionWindowOpen
                                Tool.QUICK_BRUSH -> vm.quickBrushWindowOpen
                                Tool.QUICK_COLOR -> vm.quickColorWindowOpen
                                Tool.QUICK_OKLCH -> vm.quickOklchWindowOpen
                                Tool.QUICK_LAYER -> vm.quickLayerWindowOpen
                                Tool.DRAWING_GUIDE -> vm.drawingGuide.mode != GuideMode.OFF
                                Tool.SYMMETRY -> vm.drawingGuide.mode == GuideMode.SYMMETRY
                                Tool.PERSPECTIVE -> vm.drawingGuide.mode == GuideMode.PERSPECTIVE
                                else -> tool == t
                            },
                            emphasizeColorIconOnSelect = customIcon.usesColorSelectEmphasis(),
                        ) { tintColor, iconSize ->
                            ToolIconGlyph(
                                tool = t,
                                customIcon = customIcon,
                                tint = if (isLockedOut) tintColor.copy(alpha = 0.35f) else tintColor,
                                size = iconSize,
                                contentDescription = toolName,
                                resolveFile = { vm.resolveCustomToolIconFile(it) },
                            )
                        }
                    }
                }

                PinnedPluginRailButtons(
                    vm = vm,
                    tool = tool,
                    boxModifier = Modifier.fillMaxHeight(),
                    buttonModifier = Modifier.fillMaxHeight().width(32.dp),
                    onClearTooltip = { tooltipTool = null },
                )

                // More tools button
                val moreToolsTint by androidx.compose.animation.animateColorAsState(if (isMoreToolsActive) Morandi.accent else Morandi.icon, androidx.compose.animation.core.tween(200))
                val moreSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(32.dp)
                        .pressScale(moreSource, pressedScale = 0.90f)
                        .liquidLean(moreSource, maxOffset = 2.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .liquidHighlight(
                            moreSource,
                            color = if (isMoreToolsActive) Morandi.accent else Color.Unspecified,
                            radius = 18.dp,
                            maxAlpha = if (isMoreToolsActive) 0.18f else 0.13f,
                            drawBehindContent = true,
                        )
                        .clickable(interactionSource = moreSource, indication = null) { onToggleMoreTools() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_menu),
                        contentDescription = stringResource(R.string.tool_rail_more_tools),
                        tint = moreToolsTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                mainTools.forEach { t ->
                    val customIcon = vm.customToolIcons[t.id]
                    val toolName = t.annotatedName(vm)
                    val isLockedOut = vm.isCurrentLayerText && !t.isWindowOrGuideToggle && t != Tool.TEXT
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                        ReIconButton(
                            desc = toolName,
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                            onTap = {
                                if (t.isWindowOrGuideToggle) {
                                    tooltipTool = null
                                    onTool(t)
                                } else if (isLockedOut) {
                                    tooltipTool = null
                                    onTool(t)
                                } else if (t in listOf(Tool.BRUSH, Tool.ERASER, Tool.SMUDGE) && tool == t) {
                                    tooltipTool = null
                                    // 再点一次当前绘制工具 = 打开笔刷面板, 顺手把工具态重推给引擎:
                                    // 引擎可能被临时橡皮快照/失败的预设加载改成了别的模式, 而 UI 仍
                                    // 认为它已选中, 这时点这个按钮只会开面板, 用户就永远切不过去
                                    vm.reassertToolMode()
                                    onOpenBrush()
                                } else if (tool == t) {
                                    tooltipTool = null
                                } else {
                                    tooltipTool = t
                                    onTool(t)
                                }
                            },
                            selected = when (t) {
                                Tool.MIXING_PALETTE -> vm.mixingPaletteOpen
                                Tool.REFERENCE -> vm.referenceWindowOpen
                                Tool.SHORTCUT -> vm.quickActionWindowOpen
                                Tool.QUICK_BRUSH -> vm.quickBrushWindowOpen
                                Tool.QUICK_COLOR -> vm.quickColorWindowOpen
                                Tool.QUICK_OKLCH -> vm.quickOklchWindowOpen
                                Tool.QUICK_LAYER -> vm.quickLayerWindowOpen
                                Tool.DRAWING_GUIDE -> vm.drawingGuide.mode != GuideMode.OFF
                                Tool.SYMMETRY -> vm.drawingGuide.mode == GuideMode.SYMMETRY
                                Tool.PERSPECTIVE -> vm.drawingGuide.mode == GuideMode.PERSPECTIVE
                                else -> tool == t
                            },
                            emphasizeColorIconOnSelect = customIcon.usesColorSelectEmphasis(),
                        ) { tintColor, iconSize ->
                            ToolIconGlyph(
                                tool = t,
                                customIcon = customIcon,
                                tint = if (isLockedOut) tintColor.copy(alpha = 0.35f) else tintColor,
                                size = iconSize,
                                contentDescription = toolName,
                                resolveFile = { vm.resolveCustomToolIconFile(it) },
                            )
                        }
                        if (tooltipTool == t) {
                            val tooltipOffsetPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                            val popupAlpha = vm.popupPanelOpacity
                            val isLeftHand = vm.leftHandMode
                            Popup(
                                alignment = if (isLeftHand) Alignment.CenterEnd else Alignment.CenterStart,
                                offset = IntOffset(if (isLeftHand) -tooltipOffsetPx else tooltipOffsetPx, 0),
                                properties = androidx.compose.ui.window.PopupProperties(
                                    focusable = false,
                                    dismissOnBackPress = false,
                                    dismissOnClickOutside = false,
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .noRippleClickable {
                                            tooltipTool = null
                                            if (t in listOf(Tool.BRUSH, Tool.ERASER, Tool.SMUDGE) && tool == t) {
                                                // 同 316 行: 再点当前绘制工具时自愈工具态
                                                vm.reassertToolMode()
                                                onOpenBrush()
                                            } else {
                                                onTool(t)
                                            }
                                        }
                                        .clip(Theme.cornerShape(8.dp))
                                        .background(Morandi.panel.copy(alpha = popupAlpha))
                                        .glassBorder(Theme.cornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        t.annotatedName(vm),
                                        color = Morandi.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
                
                PinnedPluginRailButtons(
                    vm = vm,
                    tool = tool,
                    boxModifier = Modifier.fillMaxWidth(),
                    buttonModifier = Modifier.fillMaxWidth().height(32.dp),
                    onClearTooltip = { tooltipTool = null },
                )

                // More tools button
                val moreToolsTint by androidx.compose.animation.animateColorAsState(if (isMoreToolsActive) Morandi.accent else Morandi.icon, androidx.compose.animation.core.tween(200))
                val moreSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .pressScale(moreSource, pressedScale = 0.90f)
                        .liquidLean(moreSource, maxOffset = 2.dp)
                        .clip(Theme.cornerShape(10.dp))
                        .liquidHighlight(
                            moreSource,
                            color = if (isMoreToolsActive) Morandi.accent else Color.Unspecified,
                            radius = 18.dp,
                            maxAlpha = if (isMoreToolsActive) 0.18f else 0.13f,
                            drawBehindContent = true,
                        )
                        .clickable(interactionSource = moreSource, indication = null) { onToggleMoreTools() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_menu),
                        contentDescription = stringResource(R.string.tool_rail_more_tools),
                        tint = moreToolsTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Top scroll hint (gradient + breathing arrow / dot)
            if (backwardAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .align(Alignment.TopCenter)
                        .alpha(backwardAlpha)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Morandi.panel.copy(alpha = (opacity * 0.95).toFloat()),
                                    Color.Transparent,
                                )
                            )
                        ),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (arrowAlphaAnim > 0f) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = Morandi.accent,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(11.dp)
                                .offset(y = (-bounceOffset).dp)
                                .rotate(-90f)
                                .alpha(arrowAlphaAnim),
                        )
                    }
                    if (dotAlphaAnim > 0f) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(Morandi.accent)
                                .alpha(dotAlphaAnim),
                        )
                    }
                }
            }

            // Bottom scroll hint (gradient + breathing arrow / dot)
            if (forwardAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .align(Alignment.BottomCenter)
                        .alpha(forwardAlpha)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    Morandi.panel.copy(alpha = (opacity * 0.95).toFloat()),
                                )
                            )
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (arrowAlphaAnim > 0f) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = Morandi.accent,
                            modifier = Modifier
                                .padding(bottom = 2.dp)
                                .size(11.dp)
                                .offset(y = bounceOffset.dp)
                                .rotate(90f)
                                .alpha(arrowAlphaAnim),
                        )
                    }
                    if (dotAlphaAnim > 0f) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(Morandi.accent)
                                .alpha(dotAlphaAnim),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 独立的滑块面板内容 (支持纵向与横向)
 */
@Composable
fun SlidersPanelContent(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = Theme.cornerShape(16.dp),
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    opacity: Double = 1.0,
    brushSize: Double,
    canvasScale: () -> Float = { 1f },
    onBrushSize: (Double, Boolean) -> Unit,
    brushOpacity: Double,
    onOpacity: (Double, Boolean) -> Unit,
    brushColor: String,
    onOpenColor: () -> Unit,
    onColorDropStart: ((Offset) -> Unit)? = null,
    onColorDropMove: ((Offset) -> Unit)? = null,
    onColorDropEnd: ((Offset) -> Unit)? = null,
    onColorDropCancel: (() -> Unit)? = null,
    isHorizontal: Boolean = false,
) {
    val contentModifier = modifier
        // 滑块栏真实屏幕边界回写 ViewModel (CanvasTouchView 前缓冲 UI 避让用)
        .reportUiSlot(vm, UiPanelSlot.SLIDER_RAIL)
        .clip(shape)
        .then(
            if (vm.blurBackground && hazeState != null) {
                Modifier.hazeEffect(
                    state = hazeState,
                    style = Glass.barStyle(if (opacity >= 0.99) 0.90f else opacity.toFloat()),
                )
            } else {
                Modifier.background(Morandi.panel.copy(alpha = opacity.toFloat()))
            }
        )
        .glassBorder(shape)

    if (isHorizontal) {
        Row(
            modifier = contentModifier
                .onSizeChanged { vm.railSliderPanelWidthPx = it.width.toFloat() }
                .height(36.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SliderPanelColorButton(
                brushColor = brushColor,
                modifier = Modifier
                    .width(32.dp)
                    .fillMaxHeight(),
                onOpenColor = onOpenColor,
                onColorDropStart = onColorDropStart,
                onColorDropMove = onColorDropMove,
                onColorDropEnd = onColorDropEnd,
                onColorDropCancel = onColorDropCancel,
            )
            Spacer(Modifier.width(6.dp))
            BrushSizeGroup(
                vm = vm,
                hazeState = hazeState,
                brushSize = brushSize,
                canvasScale = canvasScale,
                isHorizontal = true,
                onBrushSize = onBrushSize,
            )
            Spacer(Modifier.width(8.dp))
            if (vm.quickSliderMode == 1) {
                FlowGroup(
                    vm = vm,
                    hazeState = hazeState,
                    flow = vm.brushFlow,
                    isHorizontal = true,
                    onFlow = { flow, commit -> vm.updateBrushFlow(flow, commit) },
                )
            } else {
                OpacityGroup(
                    vm = vm,
                    hazeState = hazeState,
                    opacity = brushOpacity,
                    isHorizontal = true,
                    onOpacity = onOpacity,
                )
            }
        }
    } else {
        Column(
            modifier = contentModifier
                .onSizeChanged { vm.railSliderPanelHeightPx = it.height.toFloat() }
                .padding(top = 4.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SliderPanelColorButton(
                brushColor = brushColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                onOpenColor = onOpenColor,
                onColorDropStart = onColorDropStart,
                onColorDropMove = onColorDropMove,
                onColorDropEnd = onColorDropEnd,
                onColorDropCancel = onColorDropCancel,
            )
            Spacer(Modifier.height(5.dp))
            BrushSizeGroup(
                vm = vm,
                hazeState = hazeState,
                brushSize = brushSize,
                canvasScale = canvasScale,
                isHorizontal = false,
                onBrushSize = onBrushSize,
            )
            Spacer(Modifier.height(8.dp))
            if (vm.quickSliderMode == 1) {
                FlowGroup(
                    vm = vm,
                    hazeState = hazeState,
                    flow = vm.brushFlow,
                    isHorizontal = false,
                    onFlow = { flow, commit -> vm.updateBrushFlow(flow, commit) },
                )
            } else {
                OpacityGroup(
                    vm = vm,
                    hazeState = hazeState,
                    opacity = brushOpacity,
                    isHorizontal = false,
                    onOpacity = onOpacity,
                )
            }
        }
    }
}

@Composable
private fun SliderPanelColorButton(
    brushColor: String,
    modifier: Modifier,
    onOpenColor: () -> Unit,
    onColorDropStart: ((Offset) -> Unit)?,
    onColorDropMove: ((Offset) -> Unit)?,
    onColorDropEnd: ((Offset) -> Unit)?,
    onColorDropCancel: (() -> Unit)?,
) {
    val parsedColor = remember(brushColor) {
        runCatching { parseColor(brushColor) }.getOrElse { Color.Black }
    }
    Box(
        modifier = modifier.tapOrDragGesture(
            onTap = onOpenColor,
            onDragStart = onColorDropStart,
            onDragMove = onColorDropMove,
            onDragEnd = onColorDropEnd,
            onDragCancel = onColorDropCancel,
        ),
        contentAlignment = Alignment.Center,
    ) {
        // 实心满不透明度渲染色块, 避免与半透明滑块面板底色叠加产生色差
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(parsedColor)
                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
        )
    }
}

/**
 * 悬浮模式工具栏胶囊
 */
@Composable
fun FloatingToolRailCapsule(
    modifier: Modifier = Modifier,
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    opacity: Double = 1.0,
    tool: Tool,
    onTool: (Tool) -> Unit,
    moreToolsOpen: Boolean = false,
    onToggleMoreTools: () -> Unit = {},
    onOpenBrush: () -> Unit,
    isHorizontal: Boolean = false,
    maxDimension: androidx.compose.ui.unit.Dp? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = Theme.cornerShape(18.dp)
    val sizeModifier = if (isHorizontal) {
        if (maxDimension != null) Modifier.height(36.dp).widthIn(max = maxDimension) else Modifier.height(36.dp)
    } else {
        if (maxDimension != null) Modifier.width(36.dp).heightIn(max = maxDimension) else Modifier.width(36.dp)
    }

    Box(
        modifier = modifier
            .systemHoverIcon(context)
            .then(sizeModifier)
    ) {
        ToolButtonsContent(
            modifier = Modifier.then(sizeModifier),
            shape = shape,
            vm = vm,
            hazeState = hazeState,
            opacity = opacity,
            tool = tool,
            onTool = onTool,
            moreToolsOpen = moreToolsOpen,
            onToggleMoreTools = onToggleMoreTools,
            onOpenBrush = onOpenBrush,
            isHorizontal = isHorizontal,
        )
    }
}

/**
 * 悬浮模式滑块面板胶囊
 */
@Composable
fun FloatingSliderRailCapsule(
    modifier: Modifier = Modifier,
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    opacity: Double = 1.0,
    brushSize: Double,
    canvasScale: () -> Float = { 1f },
    onBrushSize: (Double, Boolean) -> Unit,
    brushOpacity: Double,
    onOpacity: (Double, Boolean) -> Unit,
    brushColor: String,
    onOpenColor: () -> Unit,
    onColorDropStart: ((Offset) -> Unit)? = null,
    onColorDropMove: ((Offset) -> Unit)? = null,
    onColorDropEnd: ((Offset) -> Unit)? = null,
    onColorDropCancel: (() -> Unit)? = null,
    isHorizontal: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shape = Theme.cornerShape(18.dp)
    val sizeModifier = if (isHorizontal) {
        Modifier.height(36.dp)
    } else {
        Modifier.width(36.dp)
    }

    Box(
        modifier = modifier
            .systemHoverIcon(context)
            .then(sizeModifier)
    ) {
        SlidersPanelContent(
            modifier = Modifier.then(sizeModifier),
            shape = shape,
            vm = vm,
            hazeState = hazeState,
            opacity = opacity,
            brushSize = brushSize,
            canvasScale = canvasScale,
            onBrushSize = onBrushSize,
            brushOpacity = brushOpacity,
            onOpacity = onOpacity,
            brushColor = brushColor,
            onOpenColor = onOpenColor,
            onColorDropStart = onColorDropStart,
            onColorDropMove = onColorDropMove,
            onColorDropEnd = onColorDropEnd,
            onColorDropCancel = onColorDropCancel,
            isHorizontal = isHorizontal,
        )
    }
}

@DrawableRes
fun toolIcon(tool: Tool): Int =
    when (tool) {
        Tool.BRUSH -> R.drawable.ic_brush
        Tool.ERASER -> R.drawable.ic_eraser
        Tool.PICKER -> R.drawable.ic_picker
        Tool.FILL -> R.drawable.ic_fill
        Tool.ENCLOSE_FILL -> R.drawable.ic_enclose_fill
        Tool.LASSO -> R.drawable.ic_lasso
        Tool.MAGICWAND -> R.drawable.ic_magicwand
        Tool.SHAPES -> R.drawable.ic_shapes
        Tool.TEXT -> R.drawable.ic_text
        Tool.SMUDGE -> R.drawable.ic_finger_smudge
        Tool.LIQUIFY -> R.drawable.ic_liquify
        Tool.GRADIENT -> R.drawable.ic_gradient
        Tool.SELECT_RECT -> R.drawable.ic_select_rect
        Tool.SELECT_ELLIPSE -> R.drawable.ic_select_ellipse
        Tool.SELECT_POLYGON -> R.drawable.ic_select_polygon
        Tool.CROP -> R.drawable.ic_crop_frame
        Tool.MEASURE -> R.drawable.ic_ruler
        Tool.TRANSFORM -> R.drawable.ic_tf_standard
        Tool.SELECT_SIMILAR -> R.drawable.ic_select_similar
        Tool.REFERENCE -> R.drawable.ic_reference
        Tool.MIXING_PALETTE -> R.drawable.ic_droplet
        Tool.SHORTCUT -> R.drawable.ic_shortcut
        Tool.QUICK_BRUSH -> R.drawable.ic_brush_quick
        Tool.QUICK_COLOR -> R.drawable.ic_palette
        Tool.QUICK_OKLCH -> R.drawable.ic_oklch
        Tool.QUICK_LAYER -> R.drawable.ic_quick_layer
        Tool.DRAWING_GUIDE -> R.drawable.ic_grid
        Tool.SYMMETRY -> R.drawable.ic_symmetry
        Tool.PERSPECTIVE -> R.drawable.ic_perspective
        Tool.PANEL -> R.drawable.ic_panel_frame
        Tool.PLUGIN -> R.drawable.ic_plugin
        Tool.PAN -> R.drawable.ic_hand
        Tool.ZOOM -> R.drawable.ic_zoom_in
    }

@Composable
private fun PinnedPluginRailButtons(
    vm: PaintViewModel,
    tool: Tool,
    boxModifier: Modifier,
    buttonModifier: Modifier,
    onClearTooltip: () -> Unit,
) {
    val toolsByKey = remember(vm.pluginTools) { vm.pluginTools.associateBy { it.key } }
    val panelsByKey = remember(vm.pluginPanels) { vm.pluginPanels.associateBy { it.key } }
    vm.pinnedPluginEntries.forEach { key ->
        val pluginTool = toolsByKey[key]
        val pluginPanel = if (pluginTool == null) panelsByKey[key] else null
        val label = pluginTool?.name ?: pluginPanel?.name ?: return@forEach
        val iconBitmap = if (pluginTool != null) vm.pluginToolIcons[key] else vm.pluginPanelIcons[key]
        val isMono = remember(iconBitmap) {
            iconBitmap != null && com.reverie.paint.ui.painting.plugin.isMonochromeTemplateBitmap(iconBitmap)
        }
        val isSelected = if (pluginTool != null) {
            tool == Tool.PLUGIN && vm.activePluginToolKey == key
        } else {
            key in vm.openPluginPanelKeys
        }
        Box(contentAlignment = Alignment.Center, modifier = boxModifier) {
            ReIconButton(
                desc = label,
                modifier = buttonModifier,
                selected = isSelected,
                emphasizeColorIconOnSelect = iconBitmap != null && !isMono,
                onTap = {
                    onClearTooltip()
                    if (pluginTool != null) vm.selectPluginToolKey(key) else vm.togglePluginPanel(key)
                },
            ) { tintColor, iconSize ->
                if (iconBitmap != null) {
                    com.reverie.paint.ui.painting.plugin.PluginBitmapIcon(
                        bitmap = iconBitmap,
                        contentDescription = label,
                        tint = tintColor,
                        modifier = Modifier.size(iconSize),
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = label,
                        tint = tintColor,
                        modifier = Modifier.size(iconSize),
                    )
                }
            }
        }
    }
}

/** Vertical brush-size control: value + logarithmic slider, like Krita's
 * top bar. The slider is logarithmic (1..500), so small sizes get fine
 * resolution and large sizes coarse resolution - exactly Krita's
 * KisLogarithmicSliderSpinBox mapping: value = 500^fraction.
 */
@Composable
private fun BrushSizeGroup(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    brushSize: Double,
    canvasScale: () -> Float = { 1f },
    isHorizontal: Boolean = false,
    onBrushSize: (Double, Boolean) -> Unit,
) {
    val formattedValue = if (brushSize < 10.0) {
        String.format(java.util.Locale.US, "%.2f", brushSize)
    } else if (brushSize < 100.0) {
        if (brushSize % 1.0 == 0.0) "${brushSize.toInt()}" else String.format(java.util.Locale.US, "%.1f", brushSize)
    } else {
        "${kotlin.math.round(brushSize).toInt()}"
    }

    val minL = vm.brushMinSizeLimit.coerceAtLeast(0.5)
    val maxL = vm.effectiveBrushMaxSize
    val logMin = kotlin.math.ln(minL)
    val logMax = kotlin.math.ln(maxL)
    val range = (logMax - logMin).coerceAtLeast(1e-6)
    val current = brushSize.coerceIn(minL, maxL)
    val frac = ((kotlin.math.ln(current) - logMin) / range).toFloat().coerceIn(0f, 1f)

    val currentScreenRadiusPx = (brushSize * canvasScale() * 0.5).toFloat()

    if (isHorizontal) {
        ReHorizontalSlider(
            label = "S",
            title = stringResource(R.string.tool_rail_brush_size),
            iconRes = R.drawable.ic_brush,
            fraction = frac,
            onFraction = { f ->
                val raw = kotlin.math.exp(logMin + f.toDouble() * range).coerceIn(minL, maxL)
                onBrushSize(raw, false)
            },
            onRelease = { f ->
                val raw = kotlin.math.exp(logMin + f.toDouble() * range).coerceIn(minL, maxL)
                onBrushSize(raw, true)
            },
            trackWidth = vm.quickSliderHeightDp,
            trackHeight = 26,
            valueText = formattedValue,
            previewCircleRadiusPx = currentScreenRadiusPx,
            onStep = { increase ->
                val step = when {
                    brushSize < 5.0 -> 0.1
                    brushSize < 20.0 -> 0.5
                    brushSize < 100.0 -> 1.0
                    else -> 5.0
                }
                val newSize = if (increase) (brushSize + step).coerceAtMost(maxL) else (brushSize - step).coerceAtLeast(minL)
                onBrushSize(newSize, true)
            },
            quickChips = listOf(2.0, 10.0, 40.0, 120.0, 300.0)
                .filter { it in minL..maxL }
                .map { s ->
                    val label = if (s < 10.0) "${s.toInt()}px" else "${s.toInt()}px"
                    label to { onBrushSize(s, true) }
                },
            presets = vm.brushSizePresets,
            onSelectPreset = { onBrushSize(it, true) },
            onSavePreset = { idx -> vm.saveSizePreset(brushSize, idx) },
            onDeletePreset = { idx -> vm.removeSizePreset(idx) },
            formatPreset = { p ->
                if (p < 10.0) String.format(java.util.Locale.US, "%.1f", p) else "${p.toInt()}"
            },
            vm = vm,
            hazeState = hazeState,
        )
    } else {
        ReVerticalSlider(
            label = "S",
            title = stringResource(R.string.tool_rail_brush_size),
            iconRes = R.drawable.ic_brush,
            fraction = frac,
            onFraction = { f ->
                val raw = kotlin.math.exp(logMin + f.toDouble() * range).coerceIn(minL, maxL)
                onBrushSize(raw, false)
            },
            onRelease = { f ->
                val raw = kotlin.math.exp(logMin + f.toDouble() * range).coerceIn(minL, maxL)
                onBrushSize(raw, true)
            },
            trackWidth = 26,
            trackHeight = vm.quickSliderHeightDp,
            valueText = formattedValue,
            previewCircleRadiusPx = currentScreenRadiusPx,
            onStep = { increase ->
                val step = when {
                    brushSize < 5.0 -> 0.1
                    brushSize < 20.0 -> 0.5
                    brushSize < 100.0 -> 1.0
                    else -> 5.0
                }
                val newSize = if (increase) (brushSize + step).coerceAtMost(maxL) else (brushSize - step).coerceAtLeast(minL)
                onBrushSize(newSize, true)
            },
            quickChips = listOf(2.0, 10.0, 40.0, 120.0, 300.0)
                .filter { it in minL..maxL }
                .map { s ->
                    val label = if (s < 10.0) "${s.toInt()}px" else "${s.toInt()}px"
                    label to { onBrushSize(s, true) }
                },
            presets = vm.brushSizePresets,
            onSelectPreset = { onBrushSize(it, true) },
            onSavePreset = { idx -> vm.saveSizePreset(brushSize, idx) },
            onDeletePreset = { idx -> vm.removeSizePreset(idx) },
            formatPreset = { p ->
                if (p < 10.0) String.format(java.util.Locale.US, "%.1f", p) else "${p.toInt()}"
            },
            vm = vm,
            hazeState = hazeState,
        )
    }
}

/** Vertical / Horizontal opacity control: value + slider, 0..1 linear. */
@Composable
private fun OpacityGroup(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    opacity: Double,
    isHorizontal: Boolean = false,
    onOpacity: (Double, Boolean) -> Unit,
) {
    val pct = opacity * 100.0
    val formattedValue = if (pct < 10.0) {
        String.format(java.util.Locale.US, "%.1f%%", pct)
    } else {
        "${pct.roundToInt()}%"
    }

    if (isHorizontal) {
        ReHorizontalSlider(
            label = "O",
            title = stringResource(R.string.tool_rail_opacity),
            iconRes = R.drawable.ic_opacity,
            fraction = opacity.toFloat(),
            onFraction = { frac -> onOpacity(frac.toDouble(), false) },
            onRelease = { frac -> onOpacity(frac.toDouble(), true) },
            trackWidth = vm.quickSliderHeightDp,
            trackHeight = 26,
            valueText = formattedValue,
            onStep = { increase ->
                val step = 0.01
                val newOpacity = if (increase) (opacity + step).coerceAtMost(1.0) else (opacity - step).coerceAtLeast(0.01)
                onOpacity(newOpacity, true)
            },
            quickChips = listOf(
                "25%" to { onOpacity(0.25, true) },
                "50%" to { onOpacity(0.50, true) },
                "75%" to { onOpacity(0.75, true) },
                "100%" to { onOpacity(1.00, true) },
            ),
            presets = vm.brushOpacityPresets,
            onSelectPreset = { onOpacity(it, true) },
            onSavePreset = { idx -> vm.saveOpacityPreset(opacity, idx) },
            onDeletePreset = { idx -> vm.removeOpacityPreset(idx) },
            formatPreset = { p -> "${(p * 100).roundToInt()}%" },
            vm = vm,
            hazeState = hazeState,
        )
    } else {
        ReVerticalSlider(
            label = "O",
            title = stringResource(R.string.tool_rail_opacity),
            iconRes = R.drawable.ic_opacity,
            fraction = opacity.toFloat(),
            onFraction = { frac -> onOpacity(frac.toDouble(), false) },
            onRelease = { frac -> onOpacity(frac.toDouble(), true) },
            trackWidth = 26,
            trackHeight = vm.quickSliderHeightDp,
            valueText = formattedValue,
            onStep = { increase ->
                val step = 0.01
                val newOpacity = if (increase) (opacity + step).coerceAtMost(1.0) else (opacity - step).coerceAtLeast(0.01)
                onOpacity(newOpacity, true)
            },
            quickChips = listOf(
                "25%" to { onOpacity(0.25, true) },
                "50%" to { onOpacity(0.50, true) },
                "75%" to { onOpacity(0.75, true) },
                "100%" to { onOpacity(1.00, true) },
            ),
            presets = vm.brushOpacityPresets,
            onSelectPreset = { onOpacity(it, true) },
            onSavePreset = { idx -> vm.saveOpacityPreset(opacity, idx) },
            onDeletePreset = { idx -> vm.removeOpacityPreset(idx) },
            formatPreset = { p -> "${(p * 100).roundToInt()}%" },
            vm = vm,
            hazeState = hazeState,
        )
    }
}

/** Vertical / Horizontal flow control: value + slider, 0..1 linear. */
@Composable
private fun FlowGroup(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
    flow: Double,
    isHorizontal: Boolean = false,
    onFlow: (Double, Boolean) -> Unit,
) {
    val pct = flow * 100.0
    val formattedValue = if (pct < 10.0) {
        String.format(java.util.Locale.US, "%.1f%%", pct)
    } else {
        "${pct.roundToInt()}%"
    }

    if (isHorizontal) {
        ReHorizontalSlider(
            label = "F",
            title = stringResource(R.string.tool_rail_flow),
            iconRes = R.drawable.ic_flow,
            fraction = flow.toFloat(),
            onFraction = { frac -> onFlow(frac.toDouble(), false) },
            onRelease = { frac -> onFlow(frac.toDouble(), true) },
            trackWidth = vm.quickSliderHeightDp,
            trackHeight = 26,
            valueText = formattedValue,
            onStep = { increase ->
                val step = 0.01
                val newFlow = if (increase) (flow + step).coerceAtMost(1.0) else (flow - step).coerceAtLeast(0.01)
                onFlow(newFlow, true)
            },
            quickChips = listOf(
                "25%" to { onFlow(0.25, true) },
                "50%" to { onFlow(0.50, true) },
                "75%" to { onFlow(0.75, true) },
                "100%" to { onFlow(1.00, true) },
            ),
            presets = vm.brushFlowPresets,
            onSelectPreset = { onFlow(it, true) },
            onSavePreset = { idx -> vm.saveFlowPreset(flow, idx) },
            onDeletePreset = { idx -> vm.removeFlowPreset(idx) },
            formatPreset = { p -> "${(p * 100).roundToInt()}%" },
            vm = vm,
            hazeState = hazeState,
        )
    } else {
        ReVerticalSlider(
            label = "F",
            title = stringResource(R.string.tool_rail_flow),
            iconRes = R.drawable.ic_flow,
            fraction = flow.toFloat(),
            onFraction = { frac -> onFlow(frac.toDouble(), false) },
            onRelease = { frac -> onFlow(frac.toDouble(), true) },
            trackWidth = 26,
            trackHeight = vm.quickSliderHeightDp,
            valueText = formattedValue,
            onStep = { increase ->
                val step = 0.01
                val newFlow = if (increase) (flow + step).coerceAtMost(1.0) else (flow - step).coerceAtLeast(0.01)
                onFlow(newFlow, true)
            },
            quickChips = listOf(
                "25%" to { onFlow(0.25, true) },
                "50%" to { onFlow(0.50, true) },
                "75%" to { onFlow(0.75, true) },
                "100%" to { onFlow(1.00, true) },
            ),
            presets = vm.brushFlowPresets,
            onSelectPreset = { onFlow(it, true) },
            onSavePreset = { idx -> vm.saveFlowPreset(flow, idx) },
            onDeletePreset = { idx -> vm.removeFlowPreset(idx) },
            formatPreset = { p -> "${(p * 100).roundToInt()}%" },
            vm = vm,
            hazeState = hazeState,
        )
    }
}
