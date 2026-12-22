/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPanelHost.kt - 插件悬浮面板宿主 (形态对齐内置快捷小窗: 紧凑窗 + 顶部拖动手柄 + 可折叠成小球)
 *
 * 居中拖动手柄 + offset 定位 + reportUiSlot + evadablePanelSurface/Content (对齐 QuickColorWindow / QuickLayerWindow),
 * 拖拽用 clampPlacedWindowOrigin 夹取在宿主可视区内; 每个打开的面板按打开顺序占用
 * PLUGIN_PANEL_A / PLUGIN_PANEL_B 槽位。
 * 内容两种形态: 声明了 params 的用紧凑声明式参数 + 运行/重置; 没声明的由脚本渲染控件树。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginPanelEntry
import com.reverie.paint.core.closePluginPanel
import com.reverie.paint.core.dispatchPluginPanelSurfaceAction
import com.reverie.paint.core.ensurePluginPanelParams
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.openPluginPanelKeys
import com.reverie.paint.core.persistPluginPanelState
import com.reverie.paint.core.pluginDocGeneration
import com.reverie.paint.core.pluginPanelCollapsed
import com.reverie.paint.core.pluginPanelIcons
import com.reverie.paint.core.pluginPanelParams
import com.reverie.paint.core.pluginPanelPositions
import com.reverie.paint.core.pluginPanelSizes
import com.reverie.paint.core.pluginPanelSlot
import com.reverie.paint.core.pluginPanelStatuses
import com.reverie.paint.core.pluginPanelSurfaces
import com.reverie.paint.core.pluginPanelUsesHtml
import com.reverie.paint.core.pluginPanelUsesWidgets
import com.reverie.paint.core.pluginPanels
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.refreshPluginPanelSurface
import com.reverie.paint.core.resetPluginPanelValues
import com.reverie.paint.core.setPluginPanelCollapsed
import com.reverie.paint.core.setPluginPanelPosition
import com.reverie.paint.core.updatePluginPanelValue
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.clampPlacedWindowOrigin
import com.reverie.paint.model.isFloatingWindowPositioned
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.resolveCollapseTransitionOrigin
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.ExternalFloatingPillHandle
import com.reverie.paint.ui.painting.FloatingPillCollapseTransition
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.painting.externalPillTouchWidthDp
import com.reverie.paint.ui.painting.floatingGripGestures
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/** 挂载所有已注册插件面板 (按 openPluginPanelKeys 做开关过渡动效, 最多同时打开两个) */
@Composable
internal fun PluginPanelHost(
    vm: PaintViewModel,
    visible: Boolean = true,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    opacity: Float = 0.94f,
) {
    val panels = vm.pluginPanels
    if (panels.isEmpty()) return
    val openSet = vm.openPluginPanelKeys.toSet()
    // 记住面板关闭前最后占用的槽位, 以便退出动画期间仍保持正确槽位而不再新占用/覆盖槽位上报
    val lastSlotByKey = remember { mutableStateMapOf<String, UiPanelSlot>() }
    panels.forEach { entry ->
        val isOpen = entry.key in openSet
        val activeSlot = vm.pluginPanelSlot(entry.key)
        if (activeSlot != null) {
            lastSlotByKey[entry.key] = activeSlot
        }
        val slot = activeSlot ?: lastSlotByKey[entry.key] ?: UiPanelSlot.PLUGIN_PANEL_A
        key(entry.key) {
            AnimatedVisibility(
                visible = isOpen && visible,
                enter = fadeIn(Motion.enterSpring()) + scaleIn(Motion.enterSpring(), initialScale = 0.92f),
                exit = fadeOut(Motion.exitTween(150)) + scaleOut(Motion.exitTween(150), targetScale = 0.92f),
                modifier = modifier,
            ) {
                PluginPanelWindow(
                    vm = vm,
                    entry = entry,
                    slot = slot,
                    reportSlot = isOpen,
                    hazeState = hazeState,
                    opacity = opacity,
                )
            }
        }
    }
}

@Composable
private fun PluginPanelWindow(
    vm: PaintViewModel,
    entry: PluginPanelEntry,
    slot: UiPanelSlot,
    reportSlot: Boolean,
    hazeState: HazeState?,
    opacity: Float,
) {
    val colors = Theme.current
    val corners = Theme.corners
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current

    val collapsed = entry.key in vm.pluginPanelCollapsed
    val windowShape = remember(collapsed, corners) {
        if (collapsed) CircleShape else RoundedCornerShape(corners.panel)
    }
    var windowSize by remember(entry.key) { mutableStateOf(IntSize.Zero) }
    var closeMenuOpen by remember(entry.key) { mutableStateOf(false) }
    var isDragging by remember(entry.key) { mutableStateOf(false) }
    var collapseTransition by remember(entry.key) { mutableStateOf<FloatingPillCollapseTransition?>(null) }
    val clampOut = remember(entry.key) { WindowOrigin() }
    val transitionScratch = remember(entry.key) { WindowOrigin() }
    val icon = vm.pluginPanelIcons[entry.key]
    val params = vm.pluginPanelParams[entry.key]
    val surface = vm.pluginPanelSurfaces[entry.key]
    val localized = vm.pluginTexts[entry.pluginId]
    val runtimeSize = vm.pluginPanelSizes[entry.key]
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val hostWidthDp = with(density) {
        val hostW = if (vm.floatingHostWidthPx > 0f) vm.floatingHostWidthPx else screenWidthPx
        hostW.toDp().value
    }
    val hostHeightDp = with(density) {
        val hostH = if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx else screenHeightPx
        hostH.toDp().value
    }
    val maxPanelWidthDp = (hostWidthDp - 24f).roundToInt().coerceIn(120, 560)
    val targetWidthDp = (runtimeSize?.first?.takeIf { it > 0 }
        ?: entry.width
        ?: surface?.tree?.width
        ?: 212).coerceIn(120, maxPanelWidthDp)
    val animatedWidthDp by animateDpAsState(
        targetValue = targetWidthDp.dp,
        animationSpec = if (Motion.currentSpeed == UiAnimationSpeed.OFF) snap() else Motion.springSpec(),
        label = "pluginPanelWidth",
    )
    val panelWidthDp = animatedWidthDp.value.roundToInt().coerceIn(120, maxPanelWidthDp)
    var colorPickerKey by remember(entry.key) { mutableStateOf<String?>(null) }

    val maxPanelContentHeightDp = (hostHeightDp - 80f).roundToInt().coerceIn(96, 640)
    val runtimeHeightDp = runtimeSize?.second?.takeIf { it > 0 }?.coerceIn(96, maxPanelContentHeightDp)
    val defaultW = with(density) { (if (collapsed) 46 else panelWidthDp).dp.toPx() }
    val defaultH = with(density) {
        val baseH = (runtimeHeightDp ?: entry.height ?: 240).toFloat()
        (if (collapsed) 46f else baseH + DragGripSpec.EXTERNAL_PILL_HEIGHT_DP).dp.toPx()
    }
    val pillGripW = with(density) { externalPillTouchWidthDp(panelWidthDp.toFloat()).dp.toPx() }
    val pillGripH = with(density) { DragGripSpec.EXTERNAL_PILL_HEIGHT_DP.dp.toPx() }

    fun computeCenteredOrigin(): Pair<Float, Float> {
        val hostW = if (vm.floatingHostWidthPx > 0f) vm.floatingHostWidthPx else screenWidthPx
        val hostH = if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx else screenHeightPx
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
        return ((hostW - curW) / 2f).coerceAtLeast(0f) to ((hostH - curH) / 2f).coerceAtLeast(0f)
    }

    fun clampWithCurrentGrip(x: Float, y: Float, hostW: Float, hostH: Float): Pair<Float, Float> {
        val w = windowSize.width.toFloat()
        val h = windowSize.height.toFloat()
        val gripLeft = if (collapsed) 0f else ((w - pillGripW) / 2f).coerceAtLeast(0f)
        val gripW = if (collapsed) w else minOf(pillGripW, w)
        val gripH = if (collapsed) h else minOf(pillGripH, h)
        clampPlacedWindowOrigin(
            x, y, hostW, hostH,
            gripLeft, 0f, gripW, gripH,
            48f * density.density,
            clampOut,
        )
        return clampOut.x to clampOut.y
    }

    LaunchedEffect(collapsed, windowSize) {
        if (collapseTransition != null && windowSize != IntSize.Zero) {
            if (Motion.currentSpeed != UiAnimationSpeed.OFF) {
                delay(220)
            }
            collapseTransition = null
            vm.persistPluginPanelState()
        }
    }

    fun toggleCollapsed(nextCollapsed: Boolean) {
        val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
        val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
        val pos = vm.pluginPanelPositions[entry.key]
        val (startX, startY) = if (pos != null && isFloatingWindowPositioned(pos.first, pos.second)) {
            if (windowSize.width > 0) clampWithCurrentGrip(pos.first, pos.second, hostW, hostH) else pos
        } else {
            computeCenteredOrigin()
        }
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
        collapseTransition = FloatingPillCollapseTransition(
            originX = startX,
            originY = startY,
            oldW = curW,
            oldH = curH,
        )
        vm.setPluginPanelCollapsed(entry.key, nextCollapsed)
    }

    // 拖拽: 首次未定位时先从当前居中位置起步 (不再跳回 (0,0)), 旋转后先夹取起点再叠加拖拽位移
    val onDragAmount: (androidx.compose.ui.geometry.Offset) -> Unit =
        { dragAmount ->
            val cur = vm.pluginPanelPositions[entry.key]
                ?.takeIf { isFloatingWindowPositioned(it.first, it.second) }
                ?: computeCenteredOrigin()
            val hostW = vm.floatingHostWidthPx
            val hostH = vm.floatingHostHeightPx
            if (hostW > 0f && hostH > 0f && windowSize.width > 0) {
                val (cx, cy) = clampWithCurrentGrip(cur.first, cur.second, hostW, hostH)
                val (nx, ny) = clampWithCurrentGrip(cx + dragAmount.x, cy + dragAmount.y, hostW, hostH)
                vm.setPluginPanelPosition(entry.key, nx, ny)
            } else {
                val nx = cur.first + dragAmount.x
                val ny = cur.second + dragAmount.y
                vm.setPluginPanelPosition(entry.key, nx.coerceAtLeast(0f), ny.coerceAtLeast(0f))
            }
        }

    Column(
        modifier = Modifier
            .offset {
                // 位置只在布局阶段读: 拖拽每帧改位不会触发整窗 (含控件树/WebView) 重组, 与内置快捷窗同一手法
                val pos = vm.pluginPanelPositions[entry.key]
                if (pos != null && isFloatingWindowPositioned(pos.first, pos.second)) {
                    val hostW = vm.floatingHostWidthPx
                    val hostH = vm.floatingHostHeightPx
                    if (hostW > 0f && hostH > 0f && windowSize.width > 0) {
                        val (cx, cy) = clampWithCurrentGrip(pos.first, pos.second, hostW, hostH)
                        IntOffset(cx.roundToInt(), cy.roundToInt())
                    } else {
                        IntOffset(pos.first.roundToInt(), pos.second.roundToInt())
                    }
                } else {
                    val origin = computeCenteredOrigin()
                    IntOffset(origin.first.roundToInt(), origin.second.roundToInt())
                }
            }
            .onSizeChanged { size ->
                windowSize = size
                if (!isDragging) {
                    val transition = collapseTransition
                    if (transition != null) {
                        val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
                        val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
                        resolveCollapseTransitionOrigin(
                            originX = transition.originX,
                            originY = transition.originY,
                            oldW = transition.oldW,
                            oldH = transition.oldH,
                            newW = size.width.toFloat(),
                            newH = size.height.toFloat(),
                            parentW = hostW,
                            parentH = hostH,
                            edgeSnapThresholdPx = 0f,
                            mode = FloatingCollapseAnchorMode.TOP_CENTER,
                            out = transitionScratch,
                        )
                        vm.setPluginPanelPosition(entry.key, transitionScratch.x, transitionScratch.y)
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!collapsed) {
            Box(contentAlignment = Alignment.Center) {
                ExternalFloatingPillHandle(
                    panelWidthDp = panelWidthDp.toFloat(),
                    gestureKey = entry.key,
                    onDragStart = {
                        isDragging = true
                        collapseTransition = null
                    },
                    onDrag = onDragAmount,
                    onDragEnd = {
                        isDragging = false
                        vm.persistPluginPanelState()
                    },
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        toggleCollapsed(true)
                    },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        closeMenuOpen = true
                    },
                )
                PluginPanelCloseMenu(
                    expanded = closeMenuOpen,
                    onDismiss = { closeMenuOpen = false },
                    onClosePanel = {
                        closeMenuOpen = false
                        vm.closePluginPanel(entry.key)
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .then(if (reportSlot) Modifier.reportUiSlot(vm, slot) else Modifier)
                .clip(windowShape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = slot,
                    shape = windowShape,
                    baseOpacity = opacity,
                    hazeState = hazeState,
                )
                .evadablePanelContent(vm, slot),
        ) {
            AnimatedContent(
                targetState = collapsed,
                transitionSpec = {
                    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(Motion.enterSpring()) + scaleIn(
                            Motion.enterSpring(),
                            initialScale = 0.86f,
                            transformOrigin = TransformOrigin(0.5f, 0f),
                        ))
                            .togetherWith(
                                fadeOut(Motion.exitTween(120)) + scaleOut(
                                    Motion.exitTween(120),
                                    targetScale = 0.86f,
                                    transformOrigin = TransformOrigin(0.5f, 0f),
                                ),
                            )
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "pluginPanelCollapse",
            ) { isCollapsed ->
                if (isCollapsed) {
                    // ---- 折叠态: 悬浮圆球 / 自适应紧凑状态胶囊 (拖拽移动 / 点击展开 / 长按弹出关闭菜单) ----
                    val ballSource = remember { MutableInteractionSource() }
                    val status = vm.pluginPanelStatuses[entry.key]
                    val hasStatusText = !status?.text.isNullOrBlank()
                    val statusAccentColor = remember(status?.color) {
                        status?.color?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
                    }
                    val ringColor = remember(status?.progressColor, statusAccentColor, colors.accent) {
                        status?.progressColor
                            ?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
                            ?: statusAccentColor
                            ?: colors.accent
                    }

                    val collapsedModifier = Modifier
                        .height(46.dp)
                        .then(
                            if (hasStatusText) {
                                Modifier.widthIn(min = 72.dp, max = 160.dp)
                            } else {
                                Modifier.width(46.dp)
                            },
                        )
                        .pressScale(ballSource, pressedScale = 0.92f)
                        .floatingGripGestures(
                            gestureKey = entry.key,
                            onDragStart = {
                                isDragging = true
                                collapseTransition = null
                            },
                            onDrag = onDragAmount,
                            onDragEnd = {
                                isDragging = false
                                vm.persistPluginPanelState()
                            },
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                toggleCollapsed(false)
                            },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                closeMenuOpen = true
                            },
                        )

                    @Composable
                    fun CollapsedIconSlot() {
                        Box(
                            modifier = Modifier.size(34.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val progress = status?.progress
                            if (progress != null) {
                                val track = colors.hairline.copy(alpha = 0.45f)
                                Canvas(modifier = Modifier.size(34.dp)) {
                                    val strokePx = 2.4.dp.toPx()
                                    drawCircle(
                                        color = track,
                                        style = Stroke(width = strokePx),
                                    )
                                    drawArc(
                                        color = ringColor,
                                        startAngle = -90f,
                                        sweepAngle = 360f * progress.coerceIn(0f, 1f),
                                        useCenter = false,
                                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                    )
                                }
                            }
                            if (icon != null) {
                                PluginBitmapIcon(
                                    bitmap = icon,
                                    contentDescription = entry.name,
                                    tint = colors.accent,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_plugin),
                                    contentDescription = entry.name,
                                    tint = colors.accent,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            if (statusAccentColor != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(statusAccentColor),
                                )
                            }
                            val badge = status?.badge
                            if (!badge.isNullOrBlank()) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(statusAccentColor ?: colors.accent)
                                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = badge,
                                        color = colors.onAccent,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = collapsedModifier,
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hasStatusText) {
                            Row(
                                modifier = Modifier.padding(start = 6.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CollapsedIconSlot()
                                Column(verticalArrangement = Arrangement.Center) {
                                    Text(
                                        text = status?.text.orEmpty(),
                                        color = colors.text,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = status?.subText
                                    if (!sub.isNullOrBlank()) {
                                        Text(
                                            text = sub,
                                            color = colors.subText,
                                            fontSize = 9.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        } else {
                            CollapsedIconSlot()
                        }
                        PluginPanelCloseMenu(
                            expanded = closeMenuOpen,
                            onDismiss = { closeMenuOpen = false },
                            onClosePanel = {
                                closeMenuOpen = false
                                vm.closePluginPanel(entry.key)
                            },
                        )
                    }
                } else {
                    val htmlMode = pluginPanelUsesHtml(entry)
                    val widgetMode = pluginPanelUsesWidgets(entry)
                    if (htmlMode) {
                        val plugin = vm.installedPlugins.firstOrNull { it.id == entry.pluginId }
                        val htmlPath = entry.htmlPath
                        if (plugin != null && htmlPath != null) {
                            val h = (runtimeHeightDp ?: entry.height ?: 240).coerceIn(96, maxPanelContentHeightDp)
                            val animH by animateDpAsState(
                                targetValue = h.dp,
                                animationSpec = if (Motion.currentSpeed == UiAnimationSpeed.OFF) snap() else Motion.springSpec(),
                                label = "pluginHtmlHeight",
                            )
                            PluginWebViewHost(
                                vm = vm,
                                plugin = plugin,
                                htmlPath = htmlPath,
                                onClosePanel = { vm.closePluginPanel(entry.key) },
                                modifier = Modifier
                                    .width(animatedWidthDp)
                                    .height(animH),
                            )
                        }
                    } else if (widgetMode) {
                        LaunchedEffect(entry.key, vm.pluginDocGeneration) {
                            vm.refreshPluginPanelSurface(entry.key)
                        }
                        Column(
                            modifier = Modifier
                                .width(animatedWidthDp)
                                .then(if (runtimeHeightDp != null) Modifier.heightIn(min = runtimeHeightDp.dp, max = runtimeHeightDp.dp) else Modifier)
                                .padding(4.dp),
                        ) {
                            val tree = surface?.tree
                            when {
                                surface?.error != null -> PluginSurfaceErrorState(
                                    error = surface.error,
                                    fontSize = 11.5.sp,
                                    onRetry = { vm.refreshPluginPanelSurface(entry.key) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                tree == null -> PluginSurfaceLoadingState(
                                    fontSize = 11.5.sp,
                                    onRetry = { vm.refreshPluginPanelSurface(entry.key) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                else -> PluginWidgetTreeView(
                                    tree = tree,
                                    enabled = !vm.pluginScriptBusy,
                                    onAction = { id, value ->
                                        vm.dispatchPluginPanelSurfaceAction(entry.key, id, value)
                                    },
                                    vm = vm,
                                    hostTitle = entry.name,
                                    // image 节点只能解析本插件命名空间 (workspace / 包内) 的字节
                                    pluginId = entry.pluginId,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = (runtimeHeightDp ?: entry.height ?: 260).coerceIn(96, maxPanelContentHeightDp).dp)
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .width(animatedWidthDp)
                                .then(if (runtimeHeightDp != null) Modifier.heightIn(min = runtimeHeightDp.dp, max = runtimeHeightDp.dp) else Modifier)
                                .padding(4.dp),
                        ) {
                            val schema = params?.schema
                            if (schema == null) {
                                PluginSurfaceLoadingState(
                                    fontSize = 11.5.sp,
                                    onRetry = { vm.ensurePluginPanelParams(entry.key) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                if (schema.params.isNotEmpty()) {
                                    CompactPluginParamList(
                                        schema = schema,
                                        values = params.values,
                                        paramLabels = localized?.paramLabels,
                                        optionLabels = localized?.optionLabels,
                                        onPickColor = { colorPickerKey = it },
                                        onValueChange = { k, v -> vm.updatePluginPanelValue(entry.key, k, v) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = (runtimeHeightDp ?: entry.height ?: 170).coerceIn(96, maxPanelContentHeightDp).dp)
                                            .verticalScroll(rememberScrollState()),
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RevoTextButton(onClick = { vm.resetPluginPanelValues(entry.key) }) {
                                        Text(stringResource(R.string.reset), fontSize = 12.sp)
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    RevoTextButton(
                                        onClick = {
                                            if (!vm.pluginScriptBusy) {
                                                vm.executePluginScript(entry.pluginId, entry.entry, params.values)
                                            }
                                        },
                                        enabled = !vm.pluginScriptBusy,
                                        primary = true,
                                    ) {
                                        Text(
                                            if (vm.pluginScriptBusy) {
                                                stringResource(R.string.plugin_script_running)
                                            } else {
                                                stringResource(R.string.plugin_script_run)
                                            },
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pickerKey = colorPickerKey
    if (pickerKey != null && params != null) {
        val def = params.schema.byKey[pickerKey] as? PluginParamDef.Color
        if (def != null) {
            val current = (params.values[pickerKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            FullColorPickerDialog(
                vm = vm,
                title = localized?.paramLabels?.get(def.key) ?: def.label,
                initialColor = Color(current),
                onColorSelected = { c ->
                    vm.updatePluginPanelValue(entry.key, pickerKey, PluginParamValue.ColorVal(c.toArgb()))
                },
                onDismiss = { colorPickerKey = null },
                allowShadingSphere = false,
            )
        } else {
            colorPickerKey = null
        }
    }
}

/** surface 加载态的兜底时长: 超过它仍没有内容就改成超时提示 + 重试入口 */
private const val PLUGIN_SURFACE_LOAD_TIMEOUT_MS = 5_000L

@Composable
private fun PluginPanelCloseMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onClosePanel: () -> Unit,
) {
    RevoDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        minWidth = 120.dp,
    ) {
        RevoDropdownMenuItem(
            text = stringResource(R.string.common_close),
            leadingIcon = { PaintingMenuIcon(R.drawable.ic_x) },
            isDestructive = true,
            onClick = onClosePanel,
        )
    }
}

/**
 * 面板/对话框共用的 surface 加载态 (无内容且无错误时挂载)。
 *
 * 加载超过 [PLUGIN_SURFACE_LOAD_TIMEOUT_MS] 仍无内容就显示超时与「重试」: 初始刷新在脚本正忙时只能入队,
 * 排空不回来就会永远停在"加载中", 必须给出用户可见的兜底出口。
 *
 * 清理: 本组件只在加载分支里挂载, 内容/错误一到 (surface 变化) 就离开组合并取消 [LaunchedEffect];
 * 面板关闭 / 对话框关闭 / 离开页面同理; 点「重试」递增 retryTick 重新计时并回调 [onRetry]。
 */
@Composable
internal fun PluginSurfaceLoadingState(
    fontSize: TextUnit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) = PaintRevoTheme {
    val colors = RevoTheme.colors
    var retryTick by remember { mutableIntStateOf(0) }
    var timedOut by remember { mutableStateOf(false) }
    LaunchedEffect(retryTick) {
        timedOut = false
        delay(PLUGIN_SURFACE_LOAD_TIMEOUT_MS)
        timedOut = true
    }
    Column(modifier = modifier) {
        Text(
            text = stringResource(
                if (timedOut) R.string.plugin_surface_load_timeout else R.string.plugin_panel_loading,
            ),
            color = colors.subText,
            fontSize = fontSize,
        )
        if (timedOut) {
            Spacer(Modifier.height(6.dp))
            RevoTextButton(
                onClick = {
                    retryTick++
                    onRetry()
                },
            ) {
                Text(stringResource(R.string.plugin_surface_retry), fontSize = fontSize)
            }
        }
    }
}

/** 面板/对话框共用的 surface 错误态 + 重试出口 */
@Composable
internal fun PluginSurfaceErrorState(
    error: String,
    fontSize: TextUnit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) = PaintRevoTheme {
    val colors = RevoTheme.colors
    Column(modifier = modifier) {
        Text(
            text = error,
            color = colors.error,
            fontSize = fontSize,
        )
        Spacer(Modifier.height(6.dp))
        RevoTextButton(onClick = onRetry) {
            Text(stringResource(R.string.plugin_surface_retry), fontSize = fontSize)
        }
    }
}
