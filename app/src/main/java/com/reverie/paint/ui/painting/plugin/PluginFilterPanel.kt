/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginFilterPanel.kt - 插件滤镜选择对话框 + 会话调整面板 (声明式参数 + 实时预览 + 单步撤销提交)
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import com.reverie.paint.core.beginPluginFilter
import com.reverie.paint.core.cancelPluginFilter
import com.reverie.paint.core.commitPluginFilter
import com.reverie.paint.core.enabledPixelFilterPlugins
import com.reverie.paint.core.pluginFilterPreviewOn
import com.reverie.paint.core.pluginFilterSchema
import com.reverie.paint.core.pluginFilterSession
import com.reverie.paint.core.pluginFilterValues
import com.reverie.paint.core.pluginShaderErrors
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.resetPluginFilterValues
import com.reverie.paint.core.togglePluginFilterPreview
import com.reverie.paint.core.updatePluginFilterValue
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.model.plugin.PluginType
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/**
 * 插件滤镜选择器 (滤镜页「插件滤镜」入口)
 */
@Composable
internal fun PluginFilterPickerDialog(
    vm: PaintViewModel,
    indices: List<Int>,
    onDismiss: () -> Unit,
    onStarted: () -> Unit,
) = PaintingRevoTheme(vm) {
    val colors = RevoTheme.colors
    val plugins = vm.enabledPixelFilterPlugins()
    RevoDialogSurface(onDismissRequest = onDismiss, maxWidth = 380.dp) {
        Text(
            text = stringResource(R.string.plugin_filters_entry),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        if (plugins.isEmpty()) {
            Text(
                text = stringResource(R.string.plugin_filters_empty),
                color = colors.subText,
                fontSize = 13.sp,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                plugins.forEach { plugin ->
                    val error = vm.pluginShaderErrors[plugin.id]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(RevoTheme.corners.md))
                            .background(colors.panel)
                            .noRippleClickable {
                                vm.beginPluginFilter(plugin.id, indices.toIntArray())
                                onStarted()
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = vm.pluginTexts[plugin.id]?.name ?: plugin.displayName,
                                color = colors.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = pluginTypeLabel(plugin.manifest!!.type) + " · " +
                                    stringResource(R.string.plugin_version, plugin.storedVersion) +
                                    (plugin.manifest.author.ifBlank { "" }.let { if (it.isEmpty()) "" else " · $it" }),
                                color = colors.subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                            if (error != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(
                                        if (plugin.manifest.type == PluginType.PIXEL_WASM) {
                                            R.string.plugin_wasm_compile_failed
                                        } else {
                                            R.string.plugin_shader_compile_failed
                                        },
                                    ),
                                    color = colors.error,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = colors.subText.copy(alpha = 0.5f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    }
}

/**
 * 插件滤镜会话调整面板 (画布底部悬浮; 画布本身显示实时预览像素)
 */
@Composable
internal fun PluginFilterPanel(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val session = vm.pluginFilterSession ?: return
    val colors = Theme.current
    val schema = vm.pluginFilterSchema
    val values = vm.pluginFilterValues
    val localized = vm.pluginTexts[session.pluginId]
    var colorPickerKey by remember { mutableStateOf<String?>(null) }
    val shape = RoundedCornerShape(Theme.corners.panel)

    Column(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .reportUiSlot(vm, UiPanelSlot.PLUGIN_FILTER_PANEL)
            .clip(shape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.PLUGIN_FILTER_PANEL,
                shape = shape,
                baseOpacity = 0.96f,
                hazeState = hazeState,
                panelColor = colors.panel,
            )
            .evadablePanelContent(vm, UiPanelSlot.PLUGIN_FILTER_PANEL)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = localized?.name ?: session.pluginName,
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            ReIconButton(
                icon = if (vm.pluginFilterPreviewOn) R.drawable.ic_eye else R.drawable.ic_eye_off,
                desc = stringResource(R.string.plugin_filter_preview),
                onTap = { vm.togglePluginFilterPreview() },
                selected = vm.pluginFilterPreviewOn,
            )
            Spacer(Modifier.width(4.dp))
            ReTextButton(
                text = stringResource(R.string.reset),
                onClick = { vm.resetPluginFilterValues() },
                fontSize = 12.5.sp,
            )
        }

        if (schema.params.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            // 与内置滤镜 HUD 同形态: 紧凑胶囊滑杆 (ReSlider) + 数值胶囊点按弹精确输入, 不用设置页大行
            CompactPluginParamList(
                schema = schema,
                values = values,
                paramLabels = localized?.paramLabels,
                optionLabels = localized?.optionLabels,
                onPickColor = { colorPickerKey = it },
                onValueChange = { k, v -> vm.updatePluginFilterValue(k, v) },
                sliderLabelWidth = 72.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReTextButton(
                text = stringResource(R.string.cancel),
                onClick = { vm.cancelPluginFilter() },
                textColor = colors.subText,
                fontSize = 14.sp,
            )
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                text = stringResource(R.string.plugin_filter_apply),
                onClick = { vm.commitPluginFilter() },
                primary = true,
                fontSize = 14.sp,
            )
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
                    vm.updatePluginFilterValue(pickerKey, PluginParamValue.ColorVal(c.toArgb()))
                },
                onDismiss = { colorPickerKey = null },
                allowShadingSphere = false,
            )
        } else {
            colorPickerKey = null
        }
    }
}