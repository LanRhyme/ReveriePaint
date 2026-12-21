/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoChevronIcon
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSettingDropdown
import top.reverienook.revo.ui.RevoSettingNavigation
import top.reverienook.revo.ui.RevoSettingSlider
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** 固定标题与操作区，仅滚动设备配置。 */
@Composable
internal fun StylusConfigDialog(
    iconRes: Int,
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 500.dp,
        modifier = Modifier.padding(vertical = 24.dp).heightIn(max = 720.dp),
        containerColor = RevoTheme.colors.panel,
    ) {
        StylusDialogHeader(iconRes = iconRes, title = title, onClose = onDismiss)
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.weight(1f, fill = false)
                .fillMaxWidth()
                .animateContentSize(RevoTheme.motion.springSpec(dampingRatio = 1f))
                .verticalScroll(rememberScrollState()),
            content = content,
        )
        Spacer(Modifier.height(16.dp))
        StylusDialogDoneButton(onDismiss)
    }
}

/** 手写笔配置弹窗分组卡片容器 (底色为 panelHi，彻底杜绝内部多层嵌套圆角) */
@Composable
internal fun StylusDialogCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.lg))
            .background(colors.panelHi)
            .padding(vertical = 4.dp),
        content = content,
    )
}

/** 分类分组标题 (莫兰迪强调色) */
@Composable
internal fun StylusDialogSectionTitle(title: String) {
    val colors = RevoTheme.colors
    Text(
        text = title,
        color = colors.accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp),
    )
}

/** 弹窗头部 (品牌徽标 + 标题 + 圆形关闭按钮) */
@Composable
internal fun StylusDialogHeader(
    badgeText: String = "",
    iconRes: Int? = null,
    title: String,
    onClose: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(colors.accent.copy(alpha = 0.15f))
                    .padding(if (iconRes == null) 8.dp else 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (iconRes != null) {
                    Icon(painterResource(iconRes), null, Modifier.size(26.dp), tint = colors.accent)
                } else Text(
                    text = badgeText,
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                color = colors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(8.dp))
        RevoIconButton(
            description = stringResource(R.string.common_close),
            onClick = onClose,
            size = 40.dp,
            iconSize = 18.dp,
            tint = colors.subText,
        ) { tint, size ->
            Icon(painterResource(R.drawable.ic_x), null, Modifier.size(size), tint)
        }
    }
}

/** 平整开关条目 */
@Composable
internal fun StylusDialogSwitchItem(
    title: String,
    summary: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    RevoSettingSwitch(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
    )
}

@Composable
internal fun StylusModelPicker(
    mode: String,
    models: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    val current = models.firstOrNull { it.first == mode } ?: models.firstOrNull() ?: return
    StylusDialogDropdownItem(
        currentText = current.second,
        options = models.map { it.second },
        onSelect = { onSelect(models[it].first) },
    )
}

@Composable
internal fun StylusModelDetails(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** 平整下拉选择条目 */
@Composable
internal fun StylusDialogDropdownItem(
    title: String? = null,
    currentText: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
) {
    if (title != null) {
        RevoSettingDropdown(
            title = title,
            options = options,
            selectedIndex = options.indexOf(currentText),
            placeholder = currentText,
            onSelect = onSelect,
        )
        return
    }

    // 型号选择器在行内与说明并排，不占用标题栏
    var expanded by remember { mutableStateOf(false) }
    Box {
        RevoTextButton(onClick = { expanded = true }, enabled = options.isNotEmpty()) {
            Text(currentText, fontSize = 12.sp)
            RevoChevronIcon(expanded, size = 12.dp)
        }
        RevoDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                RevoDropdownMenuItem(
                    text = option,
                    selected = option == currentText,
                    onClick = {
                        expanded = false
                        onSelect(index)
                    },
                )
            }
        }
    }
}

/** 平整滑块条目 */
@Composable
internal fun StylusDialogSliderItem(
    title: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    RevoSettingSlider(
        title = title,
        valueText = valueText,
        value = value,
        onValueChange = onValueChange,
    )
}

/** 平整导航条目 */
@Composable
internal fun StylusDialogNavItem(
    iconRes: Int? = null,
    title: String,
    summary: String = "",
    onClick: () -> Unit,
) {
    RevoSettingNavigation(
        title = title,
        summary = summary,
        icon = iconRes?.let { { Icon(painterResource(it), null) } },
        onClick = onClick,
    )
}

/** 组内分割线 (左右缩进 16dp) */
@Composable
internal fun StylusDialogDivider() {
    val colors = RevoTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.6.dp)
            .background(colors.hairline),
    )
}

/** 底部统一圆角操作按钮 */
@Composable
internal fun StylusDialogDoneButton(
    onClick: () -> Unit,
) {
    RevoButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
    ) { Text(stringResource(R.string.common_done)) }
}
