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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.painting.TextInputGuard
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSettingCard
import top.reverienook.revo.ui.RevoSettingGroupScope
import top.reverienook.revo.ui.RevoSettingHeader
import top.reverienook.revo.ui.RevoSettingSegment
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

/** 设置子页共用标题和滚动容器，保留单栏返回、双栏宽度与搜索定位 */
@Composable
internal fun PaintSettingsPage(
    @StringRes title: Int,
    @StringRes subtitle: Int? = null,
    showBackButton: Boolean,
    compact: Boolean,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsScrollContainer {
        Column(
            Modifier.widthIn(max = LocalSettingsContentMaxWidth.current)
                .fillMaxWidth()
                .padding(if (compact) 12.dp else 20.dp),
        ) {
            val pageTitle = stringResource(title)
            RevoSettingHeader(
                title = pageTitle,
                subtitle = subtitle?.let { stringResource(it) }.orEmpty(),
                modifier = Modifier.settingsAnchor(pageTitle).padding(bottom = if (showBackButton) 16.dp else 12.dp),
                navigationIcon = if (showBackButton) {
                    {
                        RevoIconButton(stringResource(R.string.common_back), onBack, size = 36.dp) { tint, size ->
                            Icon(painterResource(R.drawable.ic_arrow_left), null, Modifier.size(size), tint)
                        }
                    }
                } else null,
            )
            content()
            Spacer(Modifier.height(80.dp))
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

// 设置也能覆盖在画布上，输入时不要把退格键等快捷键传给绘画工具
@Composable
internal fun Modifier.settingsInputGuard(vm: PaintViewModel): Modifier {
    var focused by remember { mutableStateOf(false) }
    if (focused) TextInputGuard(vm)
    return onFocusChanged { focused = it.hasFocus }
}

@Composable
internal fun PaintSettingInput(
    vm: PaintViewModel,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    clearable: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
) {
    RevoTextInput(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).settingsInputGuard(vm),
        label = label,
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        visualTransformation = visualTransformation,
        trailingIcon = if (clearable && value.isNotEmpty()) {
            {
                RevoIconButton(
                    description = stringResource(R.string.clear),
                    onClick = { onValueChange("") },
                    size = 32.dp,
                    iconSize = 16.dp,
                ) { tint, size ->
                    Icon(painterResource(R.drawable.ic_x), null, Modifier.size(size), tint)
                }
            }
        } else null,
    )
}
