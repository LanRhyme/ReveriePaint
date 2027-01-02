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
import androidx.compose.ui.Alignment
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
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingGroupScope
import top.reverienook.revo.ui.RevoSettingHeader
import top.reverienook.revo.ui.RevoSettingSegment
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.revoTraceBorder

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
    val pageTitle = stringResource(title)
    val width = Modifier.widthIn(max = LocalSettingsContentMaxWidth.current).fillMaxWidth()
    val inset = if (compact) 12.dp else 16.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        RevoSettingHeader(
            title = pageTitle,
            subtitle = subtitle?.let { stringResource(it) }.orEmpty(),
            modifier = width.padding(horizontal = inset, vertical = 8.dp),
            navigationIcon = if (showBackButton) {
                {
                    RevoIconButton(
                        stringResource(R.string.common_back), onBack, tint = RevoTheme.colors.text,
                    ) { tint, size ->
                        Icon(painterResource(R.drawable.ic_arrow_left), null, Modifier.size(size), tint)
                    }
                }
            } else null,
        )
        SettingsScrollContainer(edgeHeight = 12.dp) {
            Column(width.settingsAnchor(pageTitle).padding(horizontal = inset)) {
                content()
                Spacer(Modifier.height(108.dp))
            }
        }
    }
}

// 搜索定位只描边，避免选中填色改变卡片和控件的对比度。
@Composable
private fun Modifier.searchTarget(title: String, first: Boolean, last: Boolean): Modifier =
    settingsAnchor(title).revoTraceBorder(
        visible = SettingsFocus.highlightTitle == title,
        shape = settingGroupShape(first, last),
        color = RevoTheme.colors.accent.copy(alpha = 0.72f),
        width = 1.dp,
    )

@Composable
internal fun PaintSettingGroup(content: PaintSettingGroupScope.() -> Unit) {
    RevoSettingGroup { PaintSettingGroupScope(this).content() }
}

internal class PaintSettingGroupScope(private val group: RevoSettingGroupScope) {
    // RevoSettingGroup 收集完所有可见行后才组合内容，普通行也会影响描边的首尾圆角。
    private var count = 0

    fun item(key: Any? = null, content: @Composable ColumnScope.() -> Unit) {
        count++
        group.item(key = key, content = content)
    }

    // 搜索索引使用原始标题，即使动态取色使可见标题变化，也要能定位到同一行
    fun searchItem(title: String, content: @Composable (String) -> Unit) {
        val index = count
        item(key = title) {
            Box(Modifier.fillMaxWidth().searchTarget(title, first = index == 0, last = index == count - 1)) {
                content(title)
            }
        }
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
        modifier = Modifier.searchTarget(title, first, last),
        first = first,
        last = last,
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
