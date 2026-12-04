/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginToolPanel.kt - 插件工具 (Tool.PLUGIN) 的属性面板
 *
 * 插件注册为工具: 插件在 manifest 的 tools[] 里声明的每一条都是独立工具 (全部工具面板单独列出),
 * 选中后面板提供工具切换 + 声明式参数 + 运行; 宏工具不落笔 (非绘制工具集合)
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.activePluginToolKey
import com.reverie.paint.core.openPluginForm
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginFormSchema
import com.reverie.paint.core.pluginFormValues
import com.reverie.paint.core.pluginFormPluginId
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginTools
import com.reverie.paint.core.selectPluginToolKey
import com.reverie.paint.core.updatePluginFormValue
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

@Composable
internal fun PluginToolPanel(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val colors = Theme.current
    val tools = vm.pluginTools
    val activeKey = vm.activePluginToolKey
    var pickerExpanded by remember { mutableStateOf(false) }
    var colorPickerKey by remember { mutableStateOf<String?>(null) }
    val shape = RoundedCornerShape(Theme.corners.panel)

    LaunchedEffect(activeKey, tools.size, vm.pluginFormPluginId) {
        val tool = tools.firstOrNull { it.key == activeKey }
        if (tool == null) {
            tools.firstOrNull()?.let { vm.selectPluginToolKey(it.key) }
        } else if (vm.pluginFormPluginId != tool.pluginId) {
            vm.openPluginForm(tool.pluginId)
        }
    }

    val activeTool = tools.firstOrNull { it.key == activeKey }
    val activePlugin = activeTool?.let { t -> vm.installedPlugins.firstOrNull { it.id == t.pluginId } }
    val schema = vm.pluginFormSchema
    val values = vm.pluginFormValues
    val localized = activeTool?.let { vm.pluginTexts[it.pluginId] }

    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .reportUiSlot(vm, UiPanelSlot.PLUGIN_TOOL_PANEL)
            .clip(shape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.PLUGIN_TOOL_PANEL,
                shape = shape,
                baseOpacity = 0.96f,
                hazeState = hazeState,
                panelColor = colors.panel,
            )
            .evadablePanelContent(vm, UiPanelSlot.PLUGIN_TOOL_PANEL)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_plugin),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = activeTool?.name ?: stringResource(R.string.plugin_tool_title),
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            ReTextButton(
                text = if (vm.pluginScriptBusy) {
                    stringResource(R.string.plugin_script_running)
                } else {
                    stringResource(R.string.plugin_script_run)
                },
                // 显式传入口: 工具身份由 activePluginToolKey 决定, 不依赖一次性的 pluginScriptEntry
                onClick = { activeTool?.let { vm.executePluginScript(it.pluginId, it.entry) } },
                enabled = !vm.pluginScriptBusy && activeTool != null,
                primary = true,
                fontSize = 13.sp,
            )
        }

        Spacer(Modifier.height(10.dp))

        if (activeTool == null) {
            Text(
                text = stringResource(R.string.plugin_tool_empty),
                color = colors.subText,
                fontSize = 12.sp,
            )
        } else {
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(9.dp))
                        .background(colors.panelHi)
                        .noRippleClickable { pickerExpanded = true }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeTool.name,
                            color = colors.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            text = (localized?.name ?: activePlugin?.displayName ?: activeTool.pluginId) +
                                (activePlugin?.manifest?.author?.ifBlank { "" }?.let { " · $it" } ?: ""),
                            color = colors.subText,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_down),
                        contentDescription = stringResource(R.string.plugin_tool_select),
                        tint = colors.subText,
                        modifier = Modifier.size(14.dp),
                    )
                }
                ReDropdownMenu(
                    expanded = pickerExpanded,
                    onDismissRequest = { pickerExpanded = false },
                ) {
                    tools.forEach { t ->
                        ReDropdownMenuItem(
                            text = t.name,
                            selected = t.key == activeKey,
                            onClick = {
                                pickerExpanded = false
                                vm.selectPluginToolKey(t.key)
                            },
                        )
                    }
                }
            }

            if (schema.params.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                PluginParamControlList(
                    vm = vm,
                    schema = schema,
                    values = values,
                    paramLabels = localized?.paramLabels,
                    optionLabels = localized?.optionLabels,
                    onPickColor = { colorPickerKey = it },
                    onValueChange = { k, v -> vm.updatePluginFormValue(k, v) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
        }
    }

    val pickerKey = colorPickerKey
    if (pickerKey != null) {
        val def = schema.byKey[pickerKey] as? PluginParamDef.Color
        if (def != null) {
            val current = (values[pickerKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            FullColorPickerDialog(
                vm = vm,
                title = localized?.paramLabels?.get(def.key) ?: def.label,
                initialColor = Color(current),
                onColorSelected = { c ->
                    vm.updatePluginFormValue(pickerKey, PluginParamValue.ColorVal(c.toArgb()))
                },
                onDismiss = { colorPickerKey = null },
                allowShadingSphere = false,
            )
        } else {
            colorPickerKey = null
        }
    }
}