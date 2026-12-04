/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPanelHost.kt - 插件声明式悬浮面板宿主
 *
 * 整窗即把手: offset 定位 + reportUiSlot + evadablePanelSurface/Content (照 PluginWindow 的做法),
 * 每个打开的面板按打开顺序占用 PLUGIN_PANEL_A / PLUGIN_PANEL_B 槽位。
 * 内容 = 面板自己的声明式参数 + 运行按钮 + 日志尾部; 运行按面板声明的 entry 调用脚本入口。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PluginPanelEntry
import com.reverie.paint.core.closePluginPanel
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.openPluginPanelKeys
import com.reverie.paint.core.pluginPanelIcons
import com.reverie.paint.core.pluginPanelParams
import com.reverie.paint.core.pluginPanelPositions
import com.reverie.paint.core.pluginPanels
import com.reverie.paint.core.pluginPanelSlot
import com.reverie.paint.core.pluginPanelSurfaces
import com.reverie.paint.core.pluginPanelUsesWidgets
import com.reverie.paint.core.dispatchPluginPanelSurfaceAction
import com.reverie.paint.core.refreshPluginPanelSurface
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.resetPluginPanelValues
import com.reverie.paint.core.setPluginPanelPosition
import com.reverie.paint.core.updatePluginPanelValue
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.ReIconButton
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
    slot: com.reverie.paint.model.UiPanelSlot,
    hazeState: HazeState?,
) {
    val colors = Theme.current
    val shape = Theme.cornerShape(14.dp)
    val pos = vm.pluginPanelPositions[entry.key] ?: (120f to 160f)
    val params = vm.pluginPanelParams[entry.key]
    var colorPickerKey by remember(entry.key) { mutableStateOf<String?>(null) }
    val icon = vm.pluginPanelIcons[entry.key]

    Column(
        modifier = Modifier
            .offset { IntOffset(pos.first.roundToInt().coerceAtLeast(0), pos.second.roundToInt().coerceAtLeast(0)) }
            .width(260.dp)
            .heightIn(max = 360.dp)
            .reportUiSlot(vm, slot)
            .clip(shape)
            .evadablePanelSurface(
                vm = vm,
                slot = slot,
                shape = shape,
                baseOpacity = 0.96f,
                hazeState = hazeState,
                panelColor = colors.panel,
            )
            .evadablePanelContent(vm, slot)
            .padding(12.dp),
    ) {
        // 标题行即拖拽把手
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(entry.key) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val cur = vm.pluginPanelPositions[entry.key] ?: (120f to 160f)
                        vm.setPluginPanelPosition(
                            entry.key,
                            (cur.first + dragAmount.x).coerceAtLeast(0f),
                            (cur.second + dragAmount.y).coerceAtLeast(0f),
                        )
                    }
                },
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_plugin),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = entry.name,
                color = colors.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ReIconButton(
                icon = R.drawable.ic_x,
                desc = stringResource(R.string.common_close),
                onTap = { vm.closePluginPanel(entry.key) },
                modifier = Modifier.size(22.dp),
                iconSize = 13.dp,
            )
        }

        Spacer(Modifier.height(8.dp))

        val widgetMode = pluginPanelUsesWidgets(entry)
        val surface = vm.pluginPanelSurfaces[entry.key]
        if (widgetMode) {
            // 控件树模式: 打开时向脚本要一棵树, 交互按无状态重入协议回传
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
                    onAction = { id, value -> vm.dispatchPluginPanelSurfaceAction(entry.key, id, value) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
            return@Column
        }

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
                        .heightIn(max = 180.dp)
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
                        vm.executePluginScript(entry.pluginId, entry.entry, params.values)
                    },
                    enabled = !vm.pluginScriptBusy,
                    primary = true,
                    fontSize = 12.sp,
                )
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
