/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingGroupScope
import top.reverienook.revo.ui.RevoSettingSegment
import top.reverienook.revo.ui.RevoTheme

/** 已迁移设置页共用主题入口，保留单栏返回、双栏宽度与搜索定位 */
@Composable
internal fun PaintSettingsPage(
    vm: PaintViewModel,
    @StringRes title: Int,
    @StringRes subtitle: Int,
    showBackButton: Boolean,
    compact: Boolean,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    PaintRevoTheme(vm) {
        SettingsScrollContainer {
            Column(
                Modifier.widthIn(max = LocalSettingsContentMaxWidth.current)
                    .fillMaxWidth()
                    .padding(if (compact) 12.dp else 20.dp),
            ) {
                SettingSubPageHeader(
                    title = stringResource(title),
                    subtitle = stringResource(subtitle),
                    showBackButton = showBackButton,
                    compact = compact,
                    onBack = onBack,
                )
                content()
                Spacer(Modifier.height(80.dp))
            }
        }
    }
}

// 搜索索引使用原始标题，即使动态取色使可见标题变化，也要能定位到同一行
internal fun RevoSettingGroupScope.searchItem(title: String, content: @Composable (String) -> Unit) {
    item(key = title, highlighted = SettingsFocus.highlightTitle == title) {
        Box(Modifier.settingsAnchor(title)) { content(title) }
    }
}

// 带展开动画的行由页面控制首尾圆角，保留退出过渡
@Composable
internal fun PaintSettingCard(
    @StringRes titleRes: Int,
    first: Boolean = false,
    last: Boolean = false,
    content: @Composable (String) -> Unit,
) {
    val title = stringResource(titleRes)
    RevoSettingCard(
        modifier = Modifier.settingsAnchor(title),
        first = first,
        last = last,
        highlighted = SettingsFocus.highlightTitle == title,
    ) { content(title) }
}

@Composable
internal fun <T> PaintSettingSegment(
    title: String,
    icon: Any,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    summary: String = "",
) {
    RevoSettingSegment(
        title = title,
        summary = summary,
        icon = { SettingIcon(icon, tint = LocalContentColor.current) },
        options = options.map { it.second },
        selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0),
        onSelect = { index -> options.getOrNull(index)?.let { onSelect(it.first) } },
    )
}

@Composable
internal fun PaintSettingDetails(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val motion = RevoTheme.motion
    AnimatedVisibility(visible = visible, enter = motion.expandEnter(), exit = motion.collapseExit()) {
        SettingGroup(content = content)
    }
}
