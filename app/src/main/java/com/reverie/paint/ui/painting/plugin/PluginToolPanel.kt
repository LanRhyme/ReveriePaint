/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginToolPanel.kt - 插件工具 (Tool.PLUGIN) 的属性面板
 *
 * 布局对齐内置工具面板 (ShapeToolPanel / FillPanel): 单行紧凑玻璃胶囊 (ToolFloatPanel)
 * 仅展示当前选中的独立插件工具: [图标 + 工具名] + [属性折叠(有参数时)] + [运行] + [关闭];
 * 宏工具不落笔 (非绘制工具集合)
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.activePluginTool
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.exitPluginTool
import com.reverie.paint.core.openPluginFormForTool
import com.reverie.paint.core.pluginFormDialogId
import com.reverie.paint.core.pluginFormLoadingStoreId
import com.reverie.paint.core.pluginFormPluginId
import com.reverie.paint.core.pluginFormSchema
import com.reverie.paint.core.pluginFormStoreId
import com.reverie.paint.core.pluginFormValues
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.pluginToolFormStoreId
import com.reverie.paint.core.pluginToolIcons
import com.reverie.paint.core.resetPluginFormValues
import com.reverie.paint.core.updatePluginFormValue
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.painting.panels.ToolActionButton
import com.reverie.paint.ui.painting.panels.ToolFloatPanel
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState

@Composable
internal fun PluginToolPanel(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val activeTool = vm.activePluginTool() ?: return
    val colors = Theme.current
    var propsOpen by remember(activeTool.key) { mutableStateOf(false) }
    var colorPickerKey by remember(activeTool.key) { mutableStateOf<String?>(null) }

    val expectedStoreId = pluginToolFormStoreId(activeTool)
    LaunchedEffect(activeTool.key, activeTool.paramsPath, vm.pluginFormDialogId) {
        if (vm.pluginFormDialogId == null &&
            (vm.pluginFormPluginId != activeTool.pluginId || vm.pluginFormStoreId != expectedStoreId) &&
            pluginFormLoadingStoreId != expectedStoreId
        ) {
            vm.openPluginFormForTool(activeTool)
        }
    }

    val formReady = vm.pluginFormPluginId == activeTool.pluginId && vm.pluginFormStoreId == expectedStoreId
    val schema = if (formReady) vm.pluginFormSchema else PluginParamSchema.EMPTY
    val values = if (formReady) vm.pluginFormValues else emptyMap()
    val localized = vm.pluginTexts[activeTool.pluginId]
    val toolIcon = vm.pluginToolIcons[activeTool.key]

    ToolFloatPanel(modifier = modifier, vm = vm, hazeState = hazeState, slot = UiPanelSlot.PLUGIN_TOOL_PANEL) {
        Column(
            modifier = Modifier.animateContentSize(
                animationSpec = Motion.springSpec(dampingRatio = 0.85f, stiffness = 500f),
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 主行: 工具标识 + [属性] + 运行 + 关闭
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.widthIn(max = 120.dp),
                ) {
                    if (toolIcon != null) {
                        PluginBitmapIcon(
                            bitmap = toolIcon,
                            contentDescription = activeTool.name,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_plugin),
                            contentDescription = activeTool.name,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = activeTool.name,
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (schema.params.isNotEmpty()) {
                    ToolActionButton(
                        iconRes = R.drawable.ic_sliders,
                        label = stringResource(
                            if (propsOpen) R.string.selection_collapse else R.string.selection_props,
                        ),
                        active = propsOpen,
                        onClick = { propsOpen = !propsOpen },
                    )
                }

                ToolActionButton(
                    iconRes = R.drawable.ic_play,
                    label = stringResource(
                        if (vm.pluginScriptBusy) R.string.plugin_script_running else R.string.plugin_script_run,
                    ),
                    primary = !vm.pluginScriptBusy,
                    active = vm.pluginScriptBusy,
                    onClick = {
                        if (!vm.pluginScriptBusy) {
                            vm.executePluginScript(
                                activeTool.pluginId,
                                activeTool.entry,
                                valuesOverride = if (formReady) values else null,
                            )
                        }
                    },
                )

                ToolActionButton(
                    iconRes = R.drawable.ic_x,
                    label = stringResource(R.string.common_close),
                    onClick = { vm.exitPluginTool() },
                )
            }

            // 折叠属性区 (与 ShapeToolPanel / FillPanel 一致, 默认收起)
            AnimatedVisibility(
                visible = propsOpen && formReady && schema.params.isNotEmpty(),
                enter = Motion.expandEnter(),
                exit = Motion.collapseExit(),
            ) {
                Column(
                    modifier = Modifier.widthIn(min = 220.dp, max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompactPluginParamList(
                        schema = schema,
                        values = values,
                        paramLabels = localized?.paramLabels,
                        optionLabels = localized?.optionLabels,
                        onPickColor = { colorPickerKey = it },
                        onValueChange = { k, v -> vm.updatePluginFormValue(k, v) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ReTextButton(
                            text = stringResource(R.string.reset),
                            onClick = { vm.resetPluginFormValues() },
                            fontSize = 11.5.sp,
                            textColor = colors.subText,
                        )
                    }
                }
            }
        }
    }

    val pickerKey = colorPickerKey
    if (pickerKey != null && formReady) {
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
