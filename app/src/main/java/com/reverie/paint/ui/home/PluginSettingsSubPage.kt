/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginSettingsSubPage.kt - 主页设置「插件管理」子页 (嵌入 PluginManagerContent)
 */
package com.reverie.paint.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.getHomeCustomBgFile
import com.reverie.paint.ui.components.ReSettingsScrollContainer
import com.reverie.paint.ui.painting.plugin.PluginManagerContent
import com.reverie.paint.ui.theme.Theme

@Composable
internal fun PluginSettingsSubPage(
    vm: PaintViewModel,
    onBack: () -> Unit,
    compact: Boolean = false,
    showBackButton: Boolean = true,
) {
    val colors = Theme.current
    ReSettingsScrollContainer(
        backgroundColor = if (vm.homeCustomBgEnabled && vm.getHomeCustomBgFile() != null) Color.Transparent else colors.bg,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = LocalSettingsContentMaxWidth.current)
                .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 12.dp else 20.dp),
        ) {
            SettingSubPageHeader(
                title = stringResource(R.string.plugin_manager_entry),
                subtitle = stringResource(R.string.plugin_manager_entry_desc),
                showBackButton = showBackButton,
                onBack = onBack,
            )
            Spacer(Modifier.height(14.dp))
            PluginManagerContent(vm, embedded = true)
            Spacer(Modifier.height(100.dp))
        }
    }
}