/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginSettingsSubPage.kt - 主页设置「插件管理」子页 (嵌入 PluginManagerContent)
 */
package com.reverie.paint.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.painting.plugin.PluginManagerContent

@Composable
internal fun PluginSettingsSubPage(
    vm: PaintViewModel,
    onBack: () -> Unit,
    compact: Boolean = false,
    showBackButton: Boolean = true,
) {
    PaintSettingsPage(
        title = R.string.plugin_manager_entry,
        subtitle = R.string.plugin_manager_entry_desc,
        showBackButton = showBackButton,
        compact = compact,
        onBack = onBack,
    ) {
        Spacer(Modifier.height(14.dp))
        PluginManagerContent(vm, embedded = true)
    }
}
