/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.ui.components.ReChevronIcon
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.theme.Motion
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
): RoundedCornerShape {
    return when {
        total <= 1 -> RoundedCornerShape(radius)
        index == 0 -> RoundedCornerShape(topStart = radius, topEnd = radius, bottomStart = smallRadius, bottomEnd = smallRadius)
        index == total - 1 -> RoundedCornerShape(topStart = smallRadius, topEnd = smallRadius, bottomStart = radius, bottomEnd = radius)
        else -> RoundedCornerShape(smallRadius)
    }
}

/** 分类分组标题 (莫兰迪强调色) */
@Composable
internal fun SettingCategoryTitle(title: String) {
    val colors = RevoTheme.colors
    val anchors = LocalSettingsAnchors.current
    val titleColor by animateColorAsState(
        targetValue = if (SettingsFocus.highlightTitle == title) colors.text else colors.accent,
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
            .padding(start = 6.dp, top = 18.dp, bottom = 8.dp),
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

/** 通用设置卡片底衬容器 */
@Composable
internal fun SettingCardBox(
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    modifier: Modifier = Modifier,
    containerColor: Color = Theme.current.panel,
    onClick: (() -> Unit)? = null,
    highlight: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = Theme.current
    val strokeColor by animateColorAsState(
        targetValue = if (highlight) colors.accent else Color.Transparent,
        animationSpec = Motion.colorSpec(),
        label = "settingCardHighlight",
    )
    val flashColor by animateColorAsState(
        targetValue = if (highlight) colors.accent.copy(alpha = 0.18f) else Color.Transparent,
        animationSpec = Motion.colorSpec(),
        label = "settingCardFlash",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .background(flashColor)
            .border(1.5.dp, strokeColor, shape)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        content()
    }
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

// 声明式插件表单也在设置页以外使用，保留其原有行组件
/**
 * 开关项卡片 (图标 + 标题 + 副标题 + ReSwitch，点击整行触发)
 */
@Composable
internal fun SettingSwitchGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = Theme.current
    SettingCardBox(
        shape = shape,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = if (enabled) { { onCheckedChange(!checked) } } else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                if (icon != null) {
                    SettingIcon(
                        icon = icon,
                        tint = if (enabled) colors.icon else colors.icon.copy(alpha = 0.4f),
                    )
                    Spacer(Modifier.width(14.dp))
                }
                Column {
                    Text(
                        text = title,
                        color = if (enabled) colors.text else colors.subText.copy(alpha = 0.5f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = summary,
                            color = if (enabled) colors.subText else colors.subText.copy(alpha = 0.4f),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            ReSwitch(
                checked = checked,
                onChecked = onCheckedChange,
                enabled = enabled,
            )
        }
    }
}

/**
 * 下拉选择卡片 (图标 + 标题 + 副标题 + 胶囊下拉按钮)
 */
@Composable
internal fun SettingDropdownGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    currentText: String,
    options: List<String>,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onSelect: (Int) -> Unit,
) {
    val colors = Theme.current
    var expanded by remember { mutableStateOf(false) }

    SettingCardBox(
        shape = shape,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = { expanded = true },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                if (icon != null) {
                    SettingIcon(icon = icon, tint = colors.icon)
                    Spacer(Modifier.width(14.dp))
                }
                Column {
                    Text(
                        text = title,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = summary,
                            color = colors.subText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Box {
                val triggerInteraction = remember { MutableInteractionSource() }
                val isPressed by triggerInteraction.collectIsPressedAsState()
                val triggerShape = RoundedCornerShape(Theme.corners.sm)
                val triggerScale by animateFloatAsState(
                    targetValue = if (isPressed || expanded) Motion.cardPressScale else 1f,
                    animationSpec = Motion.springSpec(dampingRatio = 0.80f, stiffness = 500f),
                    label = "dropdownTriggerScale",
                )
                val triggerBg by animateColorAsState(
                    targetValue = if (expanded) colors.accent.copy(alpha = 0.12f) else colors.panelHi,
                    animationSpec = Motion.colorSpec(),
                    label = "dropdownTriggerBg",
                )
                val triggerBorder by animateColorAsState(
                    targetValue = if (expanded) colors.accent.copy(alpha = 0.45f) else colors.hairline,
                    animationSpec = Motion.colorSpec(),
                    label = "dropdownTriggerBorder",
                )
                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = triggerScale
                            scaleY = triggerScale
                        }
                        .clip(triggerShape)
                        .background(triggerBg)
                        .border(0.75.dp, triggerBorder, triggerShape)
                        .clickable(interactionSource = triggerInteraction, indication = null) { expanded = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = currentText,
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(4.dp))
                    ReChevronIcon(
                        expanded = expanded,
                        tint = colors.accent,
                        size = 12.dp,
                    )
                }

                ReDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    options.forEachIndexed { idx, opt ->
                        val isSelected = opt == currentText
                        ReDropdownMenuItem(
                            text = opt,
                            selected = isSelected,
                            onClick = {
                                onSelect(idx)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 滑块调节卡片 (图标 + 标题 + 副标题 + 强调色数值 + ReSlider)
 */
@Composable
internal fun SettingSliderGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    valueText: String,
    sliderFraction: Float,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onValueChangeFinished: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit,
) {
    val colors = Theme.current
    SettingCardBox(
        shape = shape,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    if (icon != null) {
                        SettingIcon(icon = icon, tint = colors.icon)
                        Spacer(Modifier.width(14.dp))
                    }
                    Column {
                        Text(
                            text = title,
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (summary.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = summary,
                                color = colors.subText,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
                Text(
                    text = valueText,
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            ReSlider(
                value = sliderFraction.coerceIn(0f, 1f),
                onValue = onValueChange,
                onRelease = onValueChangeFinished,
            )
        }
    }
}
