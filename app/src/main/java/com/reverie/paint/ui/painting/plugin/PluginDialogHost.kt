/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginDialogHost.kt - 插件对话框宿主 (脚本控件树 + 确定/取消, 或沙盒 WebView HTML UI)
 *
 * 同时只允许一个插件对话框;
 * - 控件树模式: 打开时 action=null, 控件交互与「确定」(__confirm__) 都经沙盒回传
 * - HTML 模式: 直接挂载 PluginWebViewHost 并在底部提供「关闭」按钮
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.closePluginDialog
import com.reverie.paint.core.confirmPluginDialog
import com.reverie.paint.core.dispatchPluginDialogAction
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginDialogSession
import com.reverie.paint.core.pluginScriptBusy
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun PluginDialogHost(vm: PaintViewModel) {
    val session = vm.pluginDialogSession ?: return
    val colors = Theme.current
    val surface = session.surface
    val dialogWidth = (session.width ?: surface.tree?.width ?: 420).coerceIn(220, 460).dp

    ReDialogSurface(onDismissRequest = { vm.closePluginDialog() }, maxWidth = dialogWidth) {
        Text(
            text = session.name,
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))

        val htmlPath = session.htmlPath
        if (htmlPath != null) {
            val plugin = vm.installedPlugins.firstOrNull { it.id == session.pluginId }
            val h = (session.height ?: 300).coerceIn(140, 440)
            if (plugin != null) {
                PluginWebViewHost(
                    vm = vm,
                    plugin = plugin,
                    htmlPath = htmlPath,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(h.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ReTextButton(
                    text = stringResource(R.string.close),
                    onClick = { vm.closePluginDialog() },
                    primary = true,
                    fontSize = 13.sp,
                )
            }
        } else {
            val tree = surface.tree
            when {
                surface.error != null -> Text(
                    text = surface.error,
                    color = colors.error,
                    fontSize = 12.sp,
                )
                tree == null -> Text(
                    text = stringResource(R.string.plugin_panel_loading),
                    color = colors.subText,
                    fontSize = 12.sp,
                )
                else -> PluginWidgetTreeView(
                    tree = tree,
                    enabled = !vm.pluginScriptBusy,
                    onAction = { id, value -> vm.dispatchPluginDialogAction(id, value) },
                    vm = vm,
                    hostTitle = session.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ReTextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { vm.closePluginDialog() },
                    textColor = colors.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.width(8.dp))
                ReTextButton(
                    text = stringResource(R.string.common_confirm),
                    onClick = { vm.confirmPluginDialog() },
                    enabled = !vm.pluginScriptBusy,
                    primary = true,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
