/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginDialogHost.kt - 插件对话框宿主 (脚本控件树 / 声明式参数表单 / 沙盒 WebView HTML UI)
 *
 * 同时只允许一个插件对话框;
 * - HTML 模式: 直接挂载 PluginWebViewHost 并在底部提供「关闭」按钮
 * - 声明式参数模式: 非 HTML 且声明了 paramsPath, 渲染紧凑参数列表 + 重置/取消/运行
 * - 控件树模式: 打开时 action=null, 控件交互与「确定」(__confirm__) 都经沙盒回传
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.closePluginDialog
import com.reverie.paint.core.confirmPluginDialog
import com.reverie.paint.core.dispatchPluginDialogAction
import com.reverie.paint.core.executePluginScript
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.openPluginDialog
import com.reverie.paint.core.pluginDialogIcon
import com.reverie.paint.core.pluginDialogParams
import com.reverie.paint.core.pluginDialogSession
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.resetPluginDialogValues
import com.reverie.paint.core.updatePluginDialogValue
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private const val DIALOG_MIN_WIDTH = 220
private const val DIALOG_MAX_WIDTH = 460
private const val DIALOG_MIN_HEIGHT = 140
private const val DIALOG_MAX_HEIGHT = 480

@Composable
internal fun PluginDialogHost(vm: PaintViewModel) {
    val session = vm.pluginDialogSession ?: return
    val colors = RevoTheme.colors
    val surface = session.surface
    val dialogWidth = (session.width ?: surface.tree?.width ?: 420)
        .coerceIn(DIALOG_MIN_WIDTH, DIALOG_MAX_WIDTH).dp
    val dialogContentHeight = (session.height ?: 300)
        .coerceIn(DIALOG_MIN_HEIGHT, DIALOG_MAX_HEIGHT).dp
    val dialogScrollMaxHeight = (session.height ?: 360)
        .coerceIn(DIALOG_MIN_HEIGHT, DIALOG_MAX_HEIGHT).dp
    val dialogIcon = vm.pluginDialogIcon
    val dialogParams = vm.pluginDialogParams
    var colorPickerKey by remember(session.key) { mutableStateOf<String?>(null) }

    RevoDialogSurface(
        onDismissRequest = { vm.closePluginDialog() },
        minWidth = DIALOG_MIN_WIDTH.dp,
        maxWidth = dialogWidth,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (dialogIcon != null) {
                Image(
                    bitmap = dialogIcon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(RevoTheme.corners.xs)),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = session.name,
                color = colors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))

        val htmlPath = session.htmlPath
        val paramsPath = session.paramsPath
        if (htmlPath != null) {
            val plugin = vm.installedPlugins.firstOrNull { it.id == session.pluginId }
            if (plugin != null) {
                PluginWebViewHost(
                    vm = vm,
                    plugin = plugin,
                    htmlPath = htmlPath,
                    onClosePanel = { vm.closePluginDialog() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dialogContentHeight),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = { vm.closePluginDialog() }, primary = true) {
                    Text(stringResource(R.string.close), fontSize = 13.sp)
                }
            }
        } else if (paramsPath != null) {
            val localized = vm.pluginTexts[session.pluginId]
            if (dialogParams == null) {
                PluginSurfaceLoadingState(
                    fontSize = 12.sp,
                    onRetry = { vm.openPluginDialog(session.key) },
                )
            } else if (dialogParams.schema.params.isNotEmpty()) {
                CompactPluginParamList(
                    schema = dialogParams.schema,
                    values = dialogParams.values,
                    paramLabels = localized?.paramLabels,
                    optionLabels = localized?.optionLabels,
                    onPickColor = { colorPickerKey = it },
                    onValueChange = { k, v -> vm.updatePluginDialogValue(k, v) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = dialogScrollMaxHeight)
                        .verticalScroll(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dialogParams != null && dialogParams.schema.params.isNotEmpty()) {
                    RevoTextButton(
                        onClick = { vm.resetPluginDialogValues() },
                        contentColor = colors.subText,
                    ) {
                        Text(stringResource(R.string.reset), fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                RevoTextButton(
                    onClick = { vm.closePluginDialog() },
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        if (!vm.pluginScriptBusy && dialogParams != null) {
                            vm.executePluginScript(
                                id = session.pluginId,
                                explicitEntry = session.entry,
                                valuesOverride = dialogParams.values,
                            )
                        }
                    },
                    enabled = !vm.pluginScriptBusy && dialogParams != null,
                    primary = true,
                ) {
                    Text(
                        if (vm.pluginScriptBusy) {
                            stringResource(R.string.plugin_script_running)
                        } else {
                            stringResource(R.string.plugin_script_run)
                        },
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            val tree = surface.tree
            when {
                surface.error != null -> PluginSurfaceErrorState(
                    error = surface.error,
                    fontSize = 12.sp,
                    onRetry = { vm.openPluginDialog(session.key) },
                    modifier = Modifier.fillMaxWidth(),
                )
                tree == null -> PluginSurfaceLoadingState(
                    fontSize = 12.sp,
                    onRetry = { vm.openPluginDialog(session.key) },
                )
                else -> PluginWidgetTreeView(
                    tree = tree,
                    enabled = !vm.pluginScriptBusy,
                    onAction = { id, value -> vm.dispatchPluginDialogAction(id, value) },
                    vm = vm,
                    hostTitle = session.name,
                    // image 节点只能解析本插件命名空间 (workspace / 包内) 的字节
                    pluginId = session.pluginId,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = dialogScrollMaxHeight)
                        .verticalScroll(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(
                    onClick = { vm.closePluginDialog() },
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = { vm.confirmPluginDialog() },
                    enabled = !vm.pluginScriptBusy,
                    primary = true,
                ) {
                    Text(stringResource(R.string.common_confirm), fontSize = 13.sp)
                }
            }
        }
    }

    val pickerKey = colorPickerKey
    if (pickerKey != null && dialogParams != null) {
        val def = dialogParams.schema.byKey[pickerKey] as? PluginParamDef.Color
        if (def != null) {
            val localized = vm.pluginTexts[session.pluginId]
            val current = (dialogParams.values[pickerKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            FullColorPickerDialog(
                vm = vm,
                title = localized?.paramLabels?.get(def.key) ?: def.label,
                initialColor = Color(current),
                onColorSelected = { c ->
                    vm.updatePluginDialogValue(pickerKey, PluginParamValue.ColorVal(c.toArgb()))
                },
                onDismiss = { colorPickerKey = null },
                allowShadingSphere = false,
            )
        } else {
            colorPickerKey = null
        }
    }
}
