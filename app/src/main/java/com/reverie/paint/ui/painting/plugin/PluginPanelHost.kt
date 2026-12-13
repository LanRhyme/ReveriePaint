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
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import com.reverie.paint.core.pluginPanelSlot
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
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.clampPlacedWindowOrigin
import com.reverie.paint.model.isFloatingWindowPositioned
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.DragPillHandle
import com.reverie.paint.ui.components.PanelCloseButton
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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
    val clampOut = remember(entry.key) { WindowOrigin() }
    val icon = vm.pluginPanelIcons[entry.key]
    val params = vm.pluginPanelParams[entry.key]
    val surface = vm.pluginPanelSurfaces[entry.key]
    val localized = vm.pluginTexts[entry.pluginId]
    val panelWidthDp = (entry.width ?: surface?.tree?.width ?: 212).coerceIn(160, 420)
    var colorPickerKey by remember(entry.key) { mutableStateOf<String?>(null) }

    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val hostHeightDp = with(density) {
        val hostH = if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx else screenHeightPx
        hostH.toDp().value
    }
    val maxPanelContentHeightDp = (hostHeightDp - 96f).roundToInt().coerceIn(120, 480)
    val defaultW = with(density) { (if (collapsed) 46 else panelWidthDp).dp.toPx() }
    val defaultH = with(density) { (if (collapsed) 46 else 240).dp.toPx() }

    fun computeCenteredOrigin(): Pair<Float, Float> {
        val hostW = if (vm.floatingHostWidthPx > 0f) vm.floatingHostWidthPx else screenWidthPx
        val hostH = if (vm.floatingHostHeightPx > 0f) vm.floatingHostHeightPx else screenHeightPx
        val curW = if (windowSize.width > 0) windowSize.width.toFloat() else defaultW
        val curH = if (windowSize.height > 0) windowSize.height.toFloat() else defaultH
        return ((hostW - curW) / 2f).coerceAtLeast(0f) to ((hostH - curH) / 2f).coerceAtLeast(0f)
    }

    // 拖拽: 首次未定位时先从当前居中位置起步 (不再跳回 (0,0)), 旋转后先夹取起点再叠加拖拽位移
    // 只吃 dragAmount: 折叠小球自己 consume 事件, 展开态的手柄交给共享的 DragPillHandle (内部已 consume)
    val onDragAmount: (androidx.compose.ui.geometry.Offset) -> Unit =
        { dragAmount ->
            val cur = vm.pluginPanelPositions[entry.key]
                ?.takeIf { isFloatingWindowPositioned(it.first, it.second) }
                ?: computeCenteredOrigin()
            val hostW = vm.floatingHostWidthPx
            val hostH = vm.floatingHostHeightPx
            if (hostW > 0f && hostH > 0f && windowSize.width > 0) {
                clampPlacedWindowOrigin(
                    cur.first, cur.second, hostW, hostH,
                    0f, 0f,
                    windowSize.width.toFloat(), windowSize.height.toFloat(),
                    48f * density.density,
                    clampOut,
                )
                val nx = clampOut.x + dragAmount.x
                val ny = clampOut.y + dragAmount.y
                clampPlacedWindowOrigin(
                    nx, ny, hostW, hostH,
                    0f, 0f,
                    windowSize.width.toFloat(), windowSize.height.toFloat(),
                    48f * density.density,
                    clampOut,
                )
                vm.setPluginPanelPosition(entry.key, clampOut.x, clampOut.y)
            } else {
                val nx = cur.first + dragAmount.x
                val ny = cur.second + dragAmount.y
                vm.setPluginPanelPosition(entry.key, nx.coerceAtLeast(0f), ny.coerceAtLeast(0f))
            }
        }

    Box(
        modifier = Modifier.offset {
            // 位置只在布局阶段读: 拖拽每帧改位不会触发整窗 (含控件树/WebView) 重组, 与内置快捷窗同一手法
            val pos = vm.pluginPanelPositions[entry.key]
            if (pos != null && isFloatingWindowPositioned(pos.first, pos.second)) {
                val hostW = vm.floatingHostWidthPx
                val hostH = vm.floatingHostHeightPx
                if (hostW > 0f && hostH > 0f && windowSize.width > 0) {
                    clampPlacedWindowOrigin(
                        pos.first, pos.second, hostW, hostH,
                        0f, 0f,
                        windowSize.width.toFloat(), windowSize.height.toFloat(),
                        48f * density.density,
                        clampOut,
                    )
                    IntOffset(clampOut.x.roundToInt(), clampOut.y.roundToInt())
                } else {
                    IntOffset(pos.first.roundToInt(), pos.second.roundToInt())
                }
            } else {
                val origin = computeCenteredOrigin()
                IntOffset(origin.first.roundToInt(), origin.second.roundToInt())
            }
        },
    ) {
        Box(
            modifier = Modifier
                .then(if (reportSlot) Modifier.reportUiSlot(vm, slot) else Modifier)
                .onSizeChanged { windowSize = it }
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
                    (fadeIn(Motion.enterSpring()) + scaleIn(Motion.enterSpring(), initialScale = 0.86f))
                        .togetherWith(fadeOut(Motion.exitTween(120)) + scaleOut(Motion.exitTween(120), targetScale = 0.86f))
                        .using(SizeTransform(clip = false))
                },
                label = "pluginPanelCollapse",
            ) { isCollapsed ->
                if (isCollapsed) {
                    // ---- 折叠态: 悬浮小球, 拖拽移动 / 点击展开 (照快捷小窗的做法) ----
                    val ballSource = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .pressScale(ballSource, pressedScale = 0.92f)
                            .pointerInput(entry.key) {
                                detectDragGestures(
                                    onDragEnd = { vm.persistPluginPanelState() },
                                    onDragCancel = { vm.persistPluginPanelState() },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        onDragAmount(dragAmount)
                                    },
                                )
                            }
                            .clickable(interactionSource = ballSource, indication = null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.setPluginPanelCollapsed(entry.key, false)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (icon != null) {
                            Image(
                                bitmap = icon.asImageBitmap(),
                                contentDescription = entry.name,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_plugin),
                                contentDescription = entry.name,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .width(panelWidthDp.dp)
                            .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // 1. 顶部居中拖动手柄 (与 QuickColorWindow / QuickLayerWindow 同款, 避免与按钮抢手势)
                        //    共享组件的几何/颜色与原手绘完全一致; 原来就没有 onDragStart, 这里也不补, 保持行为不变
                        DragPillHandle(
                            onDrag = onDragAmount,
                            onDragEnd = { vm.persistPluginPanelState() },
                        )

                        Spacer(Modifier.height(2.dp))

                        // 2. 标题与操作按钮行 (纯点击, 无拖拽冲突)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (icon != null) {
                                Image(
                                    bitmap = icon.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_plugin),
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = entry.name,
                                color = colors.text,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ReIconButton(
                                icon = R.drawable.ic_chevron_down,
                                desc = stringResource(R.string.collapse),
                                onTap = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.setPluginPanelCollapsed(entry.key, true)
                                },
                                modifier = Modifier.size(22.dp),
                                size = 22.dp,
                                iconSize = 13.dp,
                                tint = colors.subText,
                            )
                            PanelCloseButton(onClose = { vm.closePluginPanel(entry.key) }, modifier = Modifier.size(22.dp))
                        }

                        Spacer(Modifier.height(8.dp))

                        val htmlMode = pluginPanelUsesHtml(entry)
                        val widgetMode = pluginPanelUsesWidgets(entry)
                        if (htmlMode) {
                            val plugin = vm.installedPlugins.firstOrNull { it.id == entry.pluginId }
                            val htmlPath = entry.htmlPath
                            if (plugin != null && htmlPath != null) {
                                val h = (entry.height ?: 240).coerceIn(120, maxPanelContentHeightDp)
                                PluginWebViewHost(
                                    vm = vm,
                                    plugin = plugin,
                                    htmlPath = htmlPath,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(h.dp),
                                )
                            }
                        } else if (widgetMode) {
                            LaunchedEffect(entry.key, vm.pluginDocGeneration) {
                                vm.refreshPluginPanelSurface(entry.key)
                            }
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
                                        .heightIn(max = (entry.height ?: 260).coerceIn(120, maxPanelContentHeightDp).dp)
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        } else {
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
                                            .heightIn(max = (entry.height ?: 170).coerceIn(120, maxPanelContentHeightDp).dp)
                                            .verticalScroll(rememberScrollState()),
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ReTextButton(
                                        text = stringResource(R.string.reset),
                                        onClick = { vm.resetPluginPanelValues(entry.key) },
                                        fontSize = 12.sp,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    ReTextButton(
                                        text = if (vm.pluginScriptBusy) {
                                            stringResource(R.string.plugin_script_running)
                                        } else {
                                            stringResource(R.string.plugin_script_run)
                                        },
                                        onClick = {
                                            if (!vm.pluginScriptBusy) {
                                                vm.executePluginScript(entry.pluginId, entry.entry, params.values)
                                            }
                                        },
                                        enabled = !vm.pluginScriptBusy,
                                        primary = true,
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
) {
    val colors = Theme.current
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
            ReTextButton(
                text = stringResource(R.string.plugin_surface_retry),
                onClick = {
                    retryTick++
                    onRetry()
                },
                fontSize = fontSize,
            )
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
) {
    val colors = Theme.current
    Column(modifier = modifier) {
        Text(
            text = error,
            color = colors.error,
            fontSize = fontSize,
        )
        Spacer(Modifier.height(6.dp))
        ReTextButton(
            text = stringResource(R.string.plugin_surface_retry),
            onClick = onRetry,
            fontSize = fontSize,
        )
    }
}
