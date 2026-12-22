/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginConsoleDialog.kt - 插件脚本控制台 (≈Krita Scripter 子集)
 *
 * 多行代码输入 + 运行 + 滚动等宽输出; 执行走插件同一白名单沙盒 (PluginScriptRuntime),
 * 宿主 API 权限沿用所选绑定插件的授权集, 未绑定时仅纯 JS 可用
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.clearPluginConsoleOutput
import com.reverie.paint.core.closePluginConsole
import com.reverie.paint.core.pluginConsoleBusy
import com.reverie.paint.core.pluginConsoleCandidates
import com.reverie.paint.core.pluginConsoleInput
import com.reverie.paint.core.pluginConsoleOutput
import com.reverie.paint.core.pluginConsolePluginId
import com.reverie.paint.core.pluginConsoleUnbound
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.runPluginConsole
import com.reverie.paint.core.selectPluginConsolePlugin
import com.reverie.paint.core.showActionToast
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginConsoleDialog(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val fieldColor = if (RevoTheme.current.dark) colors.panel else colors.panelHi
    val motion = RevoTheme.motion
    val clipboard = LocalClipboardManager.current
    val outputScroll = rememberScrollState()
    val output = vm.pluginConsoleOutput
    // 新输出追加后滚到底部 (控制台惯例)
    LaunchedEffect(output.length, motion) {
        if (motion == RevoMotion.Off) {
            outputScroll.scrollTo(outputScroll.maxValue)
        } else {
            outputScroll.animateScrollTo(outputScroll.maxValue)
        }
    }

    RevoDialogSurface(
        onDismissRequest = { vm.closePluginConsole() },
        maxWidth = 560.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.plugin_console),
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                RevoTextButton(
                    onClick = { vm.clearPluginConsoleOutput() },
                    enabled = output.isNotBlank(),
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(R.string.plugin_console_clear), fontSize = 12.5.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.plugin_console_hint),
                color = colors.subText,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
            )

            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.plugin_console_bind),
                color = colors.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RevoChip(
                    text = stringResource(R.string.plugin_console_bind_none),
                    onClick = { vm.selectPluginConsolePlugin(null) },
                    selected = vm.pluginConsoleUnbound,
                )
                vm.pluginConsoleCandidates().forEach { plugin ->
                    RevoChip(
                        text = vm.pluginTexts[plugin.id]?.name ?: plugin.displayName,
                        onClick = { vm.selectPluginConsolePlugin(plugin.id) },
                        selected = vm.pluginConsolePluginId == plugin.id,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 180.dp)
                    .clip(RoundedCornerShape(RevoTheme.corners.md))
                    .background(fieldColor)
                    .padding(12.dp),
            ) {
                BasicTextField(
                    value = vm.pluginConsoleInput,
                    onValueChange = { vm.pluginConsoleInput = it },
                    textStyle = TextStyle(
                        color = colors.text,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Default,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    decorationBox = { innerTextField ->
                        if (vm.pluginConsoleInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.plugin_console_placeholder),
                                color = colors.subText,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        innerTextField()
                    },
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(
                    onClick = { vm.runPluginConsole() },
                    enabled = !vm.pluginConsoleBusy && vm.pluginConsoleInput.isNotBlank(),
                    primary = true,
                ) {
                    Text(
                        if (vm.pluginConsoleBusy) {
                            stringResource(R.string.plugin_console_running)
                        } else {
                            stringResource(R.string.plugin_console_run)
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        if (output.isNotBlank()) {
                            clipboard.setText(AnnotatedString(output))
                            vm.showActionToast(R.string.plugin_copied)
                        }
                    },
                    enabled = output.isNotBlank(),
                    contentColor = colors.subText,
                ) {
                    Text(stringResource(R.string.common_copy))
                }
                Spacer(Modifier.weight(1f))
                RevoTextButton(onClick = { vm.closePluginConsole() }) {
                    Text(stringResource(R.string.close))
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp, max = 240.dp)
                    .clip(RoundedCornerShape(RevoTheme.corners.md))
                    .background(fieldColor)
                    .padding(12.dp),
            ) {
                if (output.isBlank()) {
                    Text(
                        text = stringResource(R.string.plugin_console_empty),
                        color = colors.subText,
                        fontSize = 12.sp,
                    )
                } else {
                    SelectionContainer {
                        Text(
                            text = output,
                            color = colors.subText,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(outputScroll),
                        )
                    }
                    RevoTopRightScrollIndicator(scrollState = outputScroll, topPadding = 2.dp, endPadding = 0.dp)
                }
            }
        }
    }
}
