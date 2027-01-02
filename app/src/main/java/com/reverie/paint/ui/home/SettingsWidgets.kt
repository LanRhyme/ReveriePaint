/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTheme

/**
 * 计算连体卡片分组的各子项形状 (对齐关于页面与现代移动端卡片规范)
 * 顶部项: 上大圆角(18dp) 下小微圆角(6dp)
 * 中间项: 四角微圆角(6dp)
 * 底部项: 上小微圆角(6dp) 下大圆角(18dp)
 * 单独项: 四角完整大圆角(18dp)
 */
fun settingGroupShape(
    index: Int,
    total: Int,
    radius: Dp = Theme.corners.card,
    smallRadius: Dp = Theme.corner(6.dp),
): Shape {
    return settingGroupShape(total <= 1 || index == 0, total <= 1 || index == total - 1, radius, smallRadius)
}

internal fun settingGroupShape(
    first: Boolean,
    last: Boolean,
    radius: Dp = Theme.corners.card,
    smallRadius: Dp = Theme.corner(6.dp),
): Shape {
    val top = if (first) radius else smallRadius
    val bottom = if (last) radius else smallRadius
    return PaintCornerShape(top, top, bottom, bottom)
}

/** 设置分组标题，折叠项的搜索定位回退到这里。 */
@Composable
internal fun SettingCategoryTitle(title: String) {
    val colors = RevoTheme.colors
    val anchors = LocalSettingsAnchors.current
    val titleColor by animateColorAsState(
        targetValue = if (SettingsFocus.highlightTitle == title) colors.accent else colors.subText,
        animationSpec = RevoTheme.motion.colorSpec(),
        label = "settingCategoryHighlight",
    )
    Text(
        text = title,
        color = titleColor,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier
            .onGloballyPositioned { anchors?.register(title, it) }
            .padding(start = 16.dp, top = 18.dp, bottom = 8.dp),
    )
}

/** 连体卡片垂直排布容器 (统一 3dp 间隙) */
@Composable
internal fun SettingGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/** 智能图标渲染组件 (支持 ImageVector / drawable res id) */
@Composable
internal fun SettingIcon(
    icon: Any?,
    modifier: Modifier = Modifier,
    tint: Color = Theme.current.icon,
) {
    when (icon) {
        is ImageVector -> {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = modifier.size(22.dp),
            )
        }
        is Int -> {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = tint,
                modifier = modifier.size(22.dp),
            )
        }
        else -> {}
    }
}
