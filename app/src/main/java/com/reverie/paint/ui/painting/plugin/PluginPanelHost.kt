/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPanelHost.kt - 插件悬浮面板宿主 (形态对齐内置快捷小窗: 紧凑窗 + 可折叠成小球)
 *
 * 整窗即把手: offset 定位 + reportUiSlot + evadablePanelSurface/Content (照 QuickColorWindow 的做法),
 * 拖拽用 clampPlacedWindowOrigin 夹取在宿主可视区内; 每个打开的面板按打开顺序占用
 * PLUGIN_PANEL_A / PLUGIN_PANEL_B 槽位。
 * 内容两种形态: 声明了 params 的用声明式参数 + 运行/重置; 没声明的由脚本渲染控件树。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginPanelEntry
import com.reverie.paint.core.closePluginPanel
import com.reverie.paint.core.dispatchPluginPanelSurfaceAction
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.openPluginPanelKeys
import com.reverie.paint.core.persistPluginPanelState
import com.reverie.paint.core.pluginPanelCollapsed
import com.reverie.paint.core.pluginPanelIcons
import com.reverie.paint.core.pluginPanelParams
import com.reverie.paint.core.pluginPanelPositions
import com.reverie.paint.core.pluginPanels
import com.reverie.paint.core.pluginPanelSlot
import com.reverie.paint.core.pluginPanelSurfaces
import com.reverie.paint.core.pluginPanelUsesWidgets
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.refreshPluginPanelSurface
import com.reverie.paint.core.resetPluginPanelValues
import com.reverie.paint.core.setPluginPanelCollapsed
import com.reverie.paint.core.setPluginPanelPosition
import com.reverie.paint.core.updatePluginPanelValue
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.clampPlacedWindowOrigin
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.PanelCloseButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

/** 挂载所有已打开的插件面板 (最多两个) */
@Composable
internal fun PluginPanelHost(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
) {
    val open = vm.openPluginPanelKeys
    if (open.isEmpty()) return
    open.forEach { key ->
        val entry = vm.pluginPanels.firstOrNull { it.key == key } ?: return@forEach
        val slot = vm.pluginPanelSlot(key) ?: return@forEach
        PluginPanelWindow(vm = vm, entry = entry, slot = slot, hazeState = hazeState)
    }
}

@Composable
private fun PluginPanelWindow(
    vm: PaintViewModel,
    entry: PluginPanelEntry,
    slot: UiPanelSlot,
    hazeState: HazeState?,
) {
    val colors = Theme.current
    val shape = Theme.cornerShape(16.dp)
    val density = LocalDensity.current

    val collapsed = entry.key in vm.pluginPanelCollapsed
    val pos = vm.pluginPanelPositions[entry.key]
    var windowSize by remember(entry.key) { mutableStateOf(IntSize.Zero) }
    val clampOut = remember(entry.key) { WindowOrigin() }
    val icon = vm.pluginPanelIcons[entry.key]
    val params = vm.pluginPanelParams[entry.key]
    var colorPickerKey by remember(entry.key) { mutableStateOf<String?>(null) }

    val defaultW = with(density) { (if (collapsed) 46 else 212).dp.toPx() }
    val defaultH = with(density) { (if (collapsed) 46 else 240).dp.toPx() }

    // 拖拽: 夹取在宿主可视区内 (无宿主尺寸时退化为不夹取, 只保证不为负)
    val onDrag: (androidx.compose.ui.input.pointer.PointerInputChange, androidx.compose.ui.geometry.Offset) -> Unit =
        { change, dragAmount ->
            change.consume()
            val cur = vm.pluginPanelPositions[entry.key]
            val nx = (cur?.first ?: 0f) + dragAmount.x
            val ny = (cur?.second ?: 0f) + dragAmount.y
            val hostW = vm.floatingHostWidthPx
            val hostH = vm.floatingHostHeightPx
            if (hostW > 0f && hostH > 0f && windowSize.width > 0) {
                clampPlacedWindowOrigin(
                    nx, ny, hostW, hostH,
                    0f, 0f,
                    windowSize.width.toFloat(), windowSize.height.toFloat(),
                    48f * density.density,
                    clampOut,
                )
                vm.setPluginPanelPosition(entry.key, clampOut.x, clampOut.y)
            } else {
                vm.setPluginPanelPosition(entry.key, nx.coerceAtLeast(0f), ny.coerceAtLeast(0f))
            }
        }

    Box(
        modifier = Modifier.offset {
            // 未定位时按宿主可视区居中 (宿主尺寸由画布容器上报, 不用屏幕尺寸, 避开刘海/工具栏)
            val hostW = vm.floatingHostWidthPx
            val hostH = vm.floatingHostHeightPx
            val x = pos?.first ?: ((hostW - defaultW) / 2f).coerceAtLeast(0f)
            val y = pos?.second ?: ((hostH - defaultH) / 2f).coerceAtLeast(0f)
            IntOffset(x.roundToInt(), y.roundToInt())
        },
    ) {
        Box(
            modifier = Modifier
                .reportUiSlot(vm, slot)
                .onSizeChanged { windowSize = it }
                .clip(if (collapsed) CircleShape else shape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = slot,
                    shape = if (collapsed) CircleShape else shape,
                    baseOpacity = 0.94f,
                    hazeState = hazeState,
                )
                .evadablePanelContent(vm, slot),
        ) {
            if (collapsed) {
                // ---- 折叠态: 悬浮小球, 拖拽移动 / 点击展开 (照快捷小窗的做法) ----
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .pointerInput(entry.key) {
                            detectDragGestures(
                                onDragEnd = { vm.persistPluginPanelState() },
                                onDragCancel = { vm.persistPluginPanelState() },
                                onDrag = onDrag,
                            )
                        }
                        .clickable { vm.setPluginPanelCollapsed(entry.key, false) },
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
                Column(modifier = Modifier.width(212.dp).padding(10.dp)) {
                    // 标题行即拖拽把手
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(entry.key) {
                                detectDragGestures(
                                    onDragEnd = { vm.persistPluginPanelState() },
                                    onDragCancel = { vm.persistPluginPanelState() },
                                    onDrag = onDrag,
                                )
                            },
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
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable { vm.setPluginPanelCollapsed(entry.key, true) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_down),
                                contentDescription = null,
                                tint = colors.subText,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        PanelCloseButton(onClose = { vm.closePluginPanel(entry.key) }, modifier = Modifier.size(22.dp))
                    }

                    Spacer(Modifier.height(8.dp))

                    val widgetMode = pluginPanelUsesWidgets(entry)
                    val surface = vm.pluginPanelSurfaces[entry.key]
                    if (widgetMode) {
                        LaunchedEffect(entry.key) { vm.refreshPluginPanelSurface(entry.key) }
                        val tree = surface?.tree
                        when {
                            surface?.error != null -> Text(
                                text = surface.error,
                                color = colors.error,
                                fontSize = 11.5.sp,
                            )
                            tree == null -> Text(
                                text = stringResource(R.string.plugin_panel_loading),
                                color = colors.subText,
                                fontSize = 11.5.sp,
                            )
                            else -> PluginWidgetTreeView(
                                tree = tree,
                                enabled = !vm.pluginScriptBusy,
                                onAction = { id, value ->
                                    vm.dispatchPluginPanelSurfaceAction(entry.key, id, value)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                                    .verticalScroll(rememberScrollState()),
                            )
                        }
                    } else {
                        val schema = params?.schema
                        if (schema == null) {
                            Text(
                                text = stringResource(R.string.plugin_panel_loading),
                                color = colors.subText,
                                fontSize = 11.5.sp,
                            )
                        } else {
                            if (schema.params.isNotEmpty()) {
                                PluginParamControlList(
                                    vm = vm,
                                    schema = schema,
                                    values = params.values,
                                    paramLabels = null,
                                    optionLabels = null,
                                    onPickColor = { colorPickerKey = it },
                                    onValueChange = { k, v -> vm.updatePluginPanelValue(entry.key, k, v) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 170.dp)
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

    val pickerKey = colorPickerKey
    if (pickerKey != null && params != null) {
        val def = params.schema.byKey[pickerKey] as? PluginParamDef.Color
        if (def != null) {
            val current = (params.values[pickerKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            FullColorPickerDialog(
                vm = vm,
                title = def.label,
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
