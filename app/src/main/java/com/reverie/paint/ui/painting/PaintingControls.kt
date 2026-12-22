/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoIconButton

/** 只在已迁移的绘画控件入口使用，沿用外层文字行高，避免 Material 正文撑高紧凑工具栏和弹窗 */
@Composable
internal fun PaintingRevoTheme(vm: PaintViewModel, content: @Composable () -> Unit) {
    val textStyle = LocalTextStyle.current
    PaintRevoTheme(vm) {
        CompositionLocalProvider(LocalTextStyle provides textStyle, content = content)
    }
}

/** 将 Android 图标资源交给 RevoUI，保留绘画工具栏的 32dp 触控尺寸 */
@Composable
internal fun PaintingIconButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
) {
    RevoIconButton(
        description = description,
        onClick = onClick,
        modifier = modifier,
        size = size,
        iconSize = iconSize,
        tint = tint,
        enabled = enabled,
        selected = selected,
    ) { glyphTint, glyphSize ->
        Icon(painterResource(icon), null, Modifier.size(glyphSize), tint = glyphTint)
    }
}

/** 菜单项通过 LocalContentColor 提供选中、禁用和危险操作的图标色。 */
@Composable
internal fun PaintingMenuIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(18.dp))
}
