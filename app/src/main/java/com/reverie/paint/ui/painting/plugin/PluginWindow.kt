/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWindow.kt - 插件快捷悬浮小窗: 已启用插件的就近运行/滤镜/色板/参数入口
 *
 * 整窗即把手的悬浮窗模式照 CountdownTimerWindow: offset 定位 + reportUiSlot +
 * evadablePanelSurface/Content + 标题行 detectDragGestures 简单 coerceIn 夹取
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.plugin.InstalledPlugin
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoTextButton

@Composable
internal fun PluginWindow(
    vm: PaintViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    hazeState: HazeState? = null,
    opacity: Float = 0.96f,
) {
    val colors = Theme.current
    val shape = RoundedCornerShape(Theme.corners.panel)
    LaunchedEffect(Unit) { vm.refreshInstalledPlugins() }

    Column(
        modifier = if (embedded) modifier.padding(8.dp) else modifier
            .offset {
                // 位置只在布局阶段读: 拖拽每帧改位不触发整窗重组
                IntOffset(
                    vm.pluginWindowX.roundToInt().coerceAtLeast(0),
                    vm.pluginWindowY.roundToInt().coerceAtLeast(0),
                )
            }
            .width(240.dp)
            .heightIn(max = 320.dp)
            .reportUiSlot(vm, UiPanelSlot.PLUGIN_WINDOW)
            .onSizeChanged { size ->
                vm.pluginWindowWidth = size.width.toFloat()
                vm.pluginWindowHeight = size.height.toFloat()
            }
            .clip(shape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.PLUGIN_WINDOW,
                shape = shape,
                baseOpacity = opacity,
                hazeState = hazeState,
            )
            .evadablePanelContent(vm, UiPanelSlot.PLUGIN_WINDOW)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 标题行即拖拽把手 (整窗夹取, 同倒计时窗)
        if (!embedded) Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { vm.persistPluginWindowState() },
                        onDragCancel = { vm.persistPluginWindowState() },
                    ) { change, drag ->
                        change.consume()
                        // 宿主未测量时 maxX/maxY 会算成 0, 把窗吸到左上角: 未测量就只保证不越负边界
                        val hostW = vm.floatingHostWidthPx
                        val hostH = vm.floatingHostHeightPx
                        val maxX = if (hostW > 0f) (hostW - vm.pluginWindowWidth).coerceAtLeast(0f) else Float.MAX_VALUE
                        val maxY = if (hostH > 0f) (hostH - vm.pluginWindowHeight).coerceAtLeast(0f) else Float.MAX_VALUE
                        vm.pluginWindowX = (vm.pluginWindowX + drag.x).coerceIn(0f, maxX)
                        vm.pluginWindowY = (vm.pluginWindowY + drag.y).coerceIn(0f, maxY)
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_plugin),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = stringResource(R.string.plugin_manager_title),
                color = colors.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            PaintingIconButton(
                icon = R.drawable.ic_x,
                description = stringResource(R.string.common_close),
                onClick = onClose,
                modifier = Modifier.size(22.dp),
                iconSize = 13.dp,
            )
        }

        if (!embedded) HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)

        val plugins = vm.installedPlugins.filter { !it.isBroken && it.enabled }
        if (plugins.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.plugin_empty),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                plugins.forEach { plugin ->
                    PluginWindowEntry(vm, plugin)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginWindowEntry(vm: PaintViewModel, plugin: InstalledPlugin) {
    val colors = Theme.current
    val manifest = plugin.manifest ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val icon = vm.pluginIcons[plugin.id]
            if (icon != null) {
                PluginBitmapIcon(
                    bitmap = icon,
                    contentDescription = null,
                    tint = colors.icon,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(colors.panelHi),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_plugin),
                        contentDescription = null,
                        tint = colors.icon,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            Text(
                text = vm.pluginTexts[plugin.id]?.name ?: plugin.displayName,
                color = colors.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = pluginTypeLabel(manifest.type) + " · " +
                stringResource(R.string.plugin_version, plugin.storedVersion),
            color = colors.subText,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (manifest.type) {
                PluginType.SCRIPT_JS -> RevoTextButton(
                    onClick = { vm.executePluginScript(plugin.id) },
                    enabled = !vm.pluginScriptBusy,
                ) {
                    Text(
                        if (vm.pluginScriptBusy) {
                            stringResource(R.string.plugin_script_running)
                        } else {
                            stringResource(R.string.plugin_script_run)
                        },
                        fontSize = 11.5.sp,
                    )
                }
                PluginType.FILTER_SHADER, PluginType.PIXEL_WASM -> RevoTextButton(
                    onClick = { vm.beginPluginFilter(plugin.id, intArrayOf(vm.currentLayerIndex)) },
                    enabled = vm.pluginFilterSession == null && vm.currentLayerIndex >= 0 && !vm.isFilterAdjustActive,
                ) {
                    Text(stringResource(R.string.plugin_filters_entry), fontSize = 11.5.sp)
                }
                PluginType.RESOURCE_PACK -> {
                    if (manifest.palettePath != null) {
                        RevoTextButton(onClick = { vm.importPluginPalette(plugin.id) }) {
                            Text(stringResource(R.string.plugin_palette_import), fontSize = 11.5.sp)
                        }
                    }
                    if (manifest.gradientPath != null) {
                        RevoTextButton(onClick = { vm.importPluginGradients(plugin.id) }) {
                            Text(stringResource(R.string.plugin_gradient_import), fontSize = 11.5.sp)
                        }
                    }
                    if (manifest.patternPath != null) {
                        RevoTextButton(onClick = { vm.importPluginPatterns(plugin.id) }) {
                            Text(stringResource(R.string.plugin_pattern_import), fontSize = 11.5.sp)
                        }
                    }
                    if (manifest.brushes.isNotEmpty()) {
                        RevoTextButton(
                            onClick = { vm.importPluginBrushes(plugin.id) },
                            enabled = !vm.pluginBrushImportBusy,
                        ) {
                            Text(
                                if (vm.pluginBrushImportBusy) {
                                    stringResource(R.string.plugin_brush_import_busy)
                                } else {
                                    stringResource(R.string.plugin_brush_import)
                                },
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
            }
            if (manifest.paramsPath != null) {
                RevoTextButton(onClick = { vm.openPluginFormDialog(plugin.id) }, contentColor = colors.subText) {
                    Text(stringResource(R.string.plugin_open_params), fontSize = 11.5.sp)
                }
            }
        }
    }
}