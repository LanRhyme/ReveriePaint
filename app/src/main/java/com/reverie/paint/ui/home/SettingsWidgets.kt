/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.components.LiquidSegmentedBar
import com.reverie.paint.ui.components.ReChevronIcon
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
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
    val colors = Theme.current
    val anchors = LocalSettingsAnchors.current
    val titleColor by animateColorAsState(
        targetValue = if (SettingsFocus.highlightTitle == title) colors.text else colors.accent,
        animationSpec = Motion.colorSpec(),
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

/**
 * 导航跳转卡片 (图标 + 标题 + 副标题 + 徽章 + Chevron)
 */
@Composable
internal fun SettingNavGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    badge: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val cardBg by animateColorAsState(
        targetValue = if (selected) {
            androidx.compose.ui.graphics.lerp(colors.panel, colors.accent, 0.15f)
        } else {
            colors.panel
        },
        animationSpec = Motion.colorSpec(),
        label = "settingNavCardBg",
    )
    val titleColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.text,
        animationSpec = Motion.colorSpec(),
        label = "settingNavTitleColor",
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.icon,
        animationSpec = Motion.colorSpec(),
        label = "settingNavIconColor",
    )
    SettingCardBox(
        shape = shape,
        containerColor = cardBg,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = onClick,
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
                    SettingIcon(icon = icon, tint = iconColor)
                    Spacer(Modifier.width(14.dp))
                }
                Column {
                    Text(
                        text = title,
                        color = titleColor,
                        fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (badge != null) {
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = if (selected) colors.accent.copy(alpha = 0.8f) else colors.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * 只读信息展示卡片 (图标 + 标题 + 副标题 + 右侧值)
 */
@Composable
internal fun SettingValueGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    value: String,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onClick: (() -> Unit)? = null,
) {
    val colors = Theme.current
    SettingCardBox(
        shape = shape,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = onClick,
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
            Text(
                text = value,
                color = colors.subText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
            )
        }
    }
}

/**
 * 单选项卡片 (单选钮 ⊙/○ + 标题 + 副标题，点击整行触发)
 */
@Composable
internal fun SettingRadioGroupItem(
    title: String,
    summary: String = "",
    selected: Boolean,
    enabled: Boolean = true,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    indentStart: Dp = 36.dp,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val targetBorderColor = when {
        !enabled -> colors.subText.copy(alpha = 0.3f)
        selected -> colors.accent
        else -> colors.subText.copy(alpha = 0.6f)
    }
    val radioBorderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = Motion.colorSpec(),
        label = "settingRadioBorderColor",
    )
    val radioBorderWidth by animateDpAsState(
        targetValue = if (selected) 5.dp else 1.5.dp,
        animationSpec = Motion.enterSpring(),
        label = "settingRadioBorderWidth",
    )
    val radioFillColor by animateColorAsState(
        targetValue = if (selected) colors.onAccent else Color.Transparent,
        animationSpec = Motion.colorSpec(),
        label = "settingRadioFillColor",
    )
    SettingCardBox(
        shape = shape,
        modifier = Modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = if (enabled) onClick else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .then(if (indentStart > 0.dp) Modifier.padding(start = indentStart) else Modifier),
            ) {
                // 莫兰迪单选圆环/圆点
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(
                            width = radioBorderWidth,
                            color = radioBorderColor,
                            shape = CircleShape,
                        )
                        .background(
                            radioFillColor,
                            shape = CircleShape,
                        ),
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        text = title,
                        color = if (enabled) colors.text else colors.subText.copy(alpha = 0.5f),
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    if (summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = summary,
                            color = if (enabled) colors.subText else colors.subText.copy(alpha = 0.4f),
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }
        }
    }
}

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

/**
 * 分段选择卡片 (图标 + 标题 + 副标题 + 胶囊分段栏)
 */
@Composable
internal fun <T> SettingSegmentGroupItem(
    icon: Any? = null,
    title: String,
    summary: String = "",
    options: List<Pair<T, String>>,
    selected: T,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onSelect: (T) -> Unit,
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
            Spacer(Modifier.height(10.dp))
            val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
            LiquidSegmentedBar(
                count = options.size,
                selectedIndex = selectedIdx,
                onSelect = { idx -> options.getOrNull(idx)?.let { onSelect(it.first) } },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
                trackColor = colors.panelHi,
                pillColor = colors.accent,
                trackCornerRadius = Theme.corners.md,
                pillCornerRadius = Theme.corners.sm,
                trackPadding = 3.dp,
            ) { idx, isActive ->
                val label = options[idx].second
                Text(
                    text = label,
                    color = if (isActive) colors.onAccent else colors.subText,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 统一信息/说明卡片 (带莫兰迪竖条标示，与关于页面软件介绍卡片完全一致)
 */
@Composable
internal fun SettingInfoCard(
    title: String = stringResource(R.string.common_info),
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.card))
            .background(colors.panel)
            .padding(18.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .height(14.dp)
                        .clip(Theme.cornerShape(2.dp))
                        .background(colors.accent),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = text,
                color = colors.subText,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

/**
 * 统一子页面导航标题栏 (圆形返回按钮与标题)
 */
@Composable
internal fun SettingSubPageHeader(
    title: String,
    subtitle: String = "",
    showBackButton: Boolean = true,
    compact: Boolean = false,
    onBack: () -> Unit = {},
) {
    val colors = Theme.current
    if (showBackButton) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.panel)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_left),
                    contentDescription = stringResource(R.string.common_back),
                    tint = colors.text,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = if (compact) 16.sp else 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, bottom = 12.dp),
        ) {
            Text(
                text = title,
                color = colors.text,
                fontSize = if (compact) 18.sp else 21.sp,
                fontWeight = FontWeight.Bold,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = colors.subText,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * 手写笔硬件设备卡片 (集成连体卡片样式)
 */
@Composable
internal fun SettingStylusDeviceRow(
    title: String,
    iconRes: Int,
    summary: String,
    isCurrentDevice: Boolean,
    isConnected: Boolean = false,
    isEnabled: Boolean = false,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(Theme.corners.card),
    onClick: (() -> Unit)? = null,
) {
    val colors = Theme.current
    SettingCardBox(
        shape = shape,
        modifier = modifier.settingsAnchor(title),
        highlight = SettingsFocus.highlightTitle == title,
        onClick = onClick,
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
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(Theme.corners.md))
                        .background(if (isConnected) colors.accent.copy(alpha = 0.12f) else colors.panelHi),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = if (isConnected) colors.accent else colors.subText,
                        modifier = Modifier.size(25.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = title,
                            modifier = Modifier.weight(1f, fill = false),
                            color = colors.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (isConnected) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Theme.corners.sm))
                                    .background(colors.accent.copy(alpha = 0.12f))
                                    .padding(horizontal = 7.dp, vertical = 1.5.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.stylus_connected),
                                    color = colors.accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else if (isCurrentDevice || isEnabled) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(Theme.corners.sm))
                                    .background(colors.panelHi)
                                    .padding(horizontal = 7.dp, vertical = 1.5.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isEnabled) R.string.stylus_device_enabled
                                        else R.string.stylus_model_supported,
                                    ),
                                    color = colors.subText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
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
            if (onClick != null) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = colors.subText.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 平板横屏左侧 Master 导航项 */
@Composable
internal fun SettingMasterNavRow(
    iconRes: Int,
    title: String,
    summary: String = "",
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    val rowBg by animateColorAsState(
        targetValue = if (isSelected) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = Motion.colorSpec(),
        label = "masterNavBg",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (isSelected) colors.accent.copy(alpha = 0.20f) else colors.panelHi.copy(alpha = 0.68f),
        animationSpec = Motion.colorSpec(),
        label = "masterNavBadgeBg",
    )
    val rowShape = RoundedCornerShape(Theme.corners.card)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowBg)
            .then(
                if (isSelected) Modifier.border(0.75.dp, colors.accent.copy(alpha = 0.28f), rowShape)
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = if (isSelected) colors.accent else colors.icon,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (isSelected) colors.accent else colors.text,
                fontSize = 14.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (summary.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = summary,
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 自定义颜色选取弹窗 (已废弃，统一使用 CompactColorPickerPopup) */
@Deprecated(
    "Use CompactColorPickerPopup instead",
    ReplaceWith("CompactColorPickerPopup(initialHex = initialHex, onColorConfirmed = onConfirm, onDismiss = onDismiss)")
)
@Composable
internal fun CustomColorDialog(
    initialHex: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    com.reverie.paint.ui.painting.panels.CompactColorPickerPopup(
        title = stringResource(R.string.color_custom),
        initialHex = initialHex,
        onColorConfirmed = onConfirm,
        onDismiss = onDismiss,
    )
}

// =========================================================================
// 兼容性留存 (供旧组件平滑过渡)
// =========================================================================

@Composable
internal fun SettingCategoryHeader(title: String) {
    SettingCategoryTitle(title)
}

@Composable
internal fun GroupedSettingsCard(
    modifier: Modifier = Modifier,
    containerColor: Color = Theme.current.panel,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.card))
            .background(containerColor)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

@Composable
internal fun SettingsCardDivider() {
    val colors = Theme.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.6.dp)
            .background(colors.hairline),
    )
}

@Composable
internal fun SettingNavRow(
    iconRes: Int? = null,
    title: String,
    summary: String,
    badge: String? = null,
    onClick: () -> Unit,
) {
    SettingNavGroupItem(
        icon = iconRes,
        title = title,
        summary = summary,
        shape = Theme.cornerShape(14.dp),
        badge = badge,
        onClick = onClick,
    )
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingSwitchGroupItem(
        title = title,
        summary = summary,
        checked = checked,
        enabled = enabled,
        shape = Theme.cornerShape(14.dp),
        onCheckedChange = onCheckedChange,
    )
}

@Composable
internal fun SettingDropdownRow(
    title: String,
    currentText: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
) {
    SettingDropdownGroupItem(
        title = title,
        currentText = currentText,
        options = options,
        shape = Theme.cornerShape(14.dp),
        onSelect = onSelect,
    )
}

@Composable
internal fun SettingSliderRow(
    title: String,
    summary: String,
    value: Float,
    onValueChange: (Float) -> Unit,
) {
    SettingSliderGroupItem(
        title = title,
        summary = summary,
        valueText = "${(value * 100).toInt()}%",
        sliderFraction = ((value - 0.2f) / 0.8f).coerceIn(0f, 1f),
        shape = Theme.cornerShape(14.dp),
        onValueChange = { f -> onValueChange((0.2f + f * 0.8f).coerceIn(0.2f, 1f)) },
    )
}

