/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.quickbrush

import com.reverie.paint.ui.components.SliderReadout
import com.reverie.paint.ui.components.transition.reorderableRowMotion
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material.icons.rounded.ViewStream
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.UI_CMD_OPEN_BRUSH_PANEL
import com.reverie.paint.core.requestUiCommand
import com.reverie.paint.core.getOrderedFavoriteBrushes
import com.reverie.paint.core.persistQuickBrushState
import com.reverie.paint.core.persistQuickBrushOrder
import com.reverie.paint.core.toggleFavoriteBrush
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.brush.rememberPresetThumb
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.painting.brush.brushCategoryDisplayName
import androidx.compose.ui.res.pluralStringResource
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/**
 * 快捷笔刷设置与排序对话框 (QuickBrushManageDialog)
 * - 宽屏采用左设置右列表双栏布局，窄屏采用分段 Tab 布局，与快捷操作弹窗视觉统一
 */
@Composable
fun QuickBrushManageDialog(
    vm: PaintViewModel,
    embedded: Boolean = false,
    onDismiss: () -> Unit,
) = PaintingRevoTheme(vm) {
    val colors = RevoTheme.colors
    val config = LocalConfiguration.current
    val isWideScreen = !embedded && config.screenWidthDp >= 640
    var selectedTab by remember { mutableIntStateOf(0) }

    val favoritePresets = remember(vm.brushPresets, vm.favoriteBrushIds, vm.quickBrushOrder) {
        vm.getOrderedFavoriteBrushes()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val dialogShape = PaintCornerShape(RevoTheme.corners.panel)
            Column(
                modifier = Modifier
                    .widthIn(max = if (isWideScreen) 660.dp else 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = if (isWideScreen) 520.dp else 600.dp)
                    .clip(dialogShape)
                    .background(colors.panel)
                    .glassBorder(dialogShape)
                    .clickable(enabled = false) {}
                    .padding(20.dp),
            ) {
                // 1. 顶部标题栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(Theme.cornerShape(10.dp))
                                .background(colors.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_brush_quick),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.quick_brush_manage_title),
                                color = colors.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.quick_brush_manage_desc),
                                color = colors.subText,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(colors.panelHi)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = "Close",
                            tint = colors.text,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 2. 主体内容区
                if (embedded) {
                    // Studio uses dock geometry. Layout preferences belong to the legacy capsule.
                    QuickBrushFavoritesSection(
                        vm = vm,
                        favoritePresets = favoritePresets,
                        onOpenBrushPanel = {
                            onDismiss()
                            vm.requestUiCommand(UI_CMD_OPEN_BRUSH_PANEL)
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                } else if (isWideScreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        QuickBrushStyleSection(
                            vm = vm,
                            onOpenBrushPanel = {
                                onDismiss()
                                vm.requestUiCommand(UI_CMD_OPEN_BRUSH_PANEL)
                            },
                            modifier = Modifier
                                .weight(1.05f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        )

                        QuickBrushFavoritesSection(
                            vm = vm,
                            favoritePresets = favoritePresets,
                            onOpenBrushPanel = null,
                            modifier = Modifier
                                .weight(1.25f)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(Theme.cornerShape(9.dp))
                            .background(colors.panelHi)
                            .padding(2.dp),
                    ) {
                        listOf(
                            "${stringResource(R.string.quick_brush_favorites_list)} (${favoritePresets.size})",
                            stringResource(R.string.quick_action_tab_style),
                        ).forEachIndexed { idx, label ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(Theme.cornerShape(7.dp))
                                    .background(if (selectedTab == idx) colors.accent else Color.Transparent)
                                    .clickable { selectedTab = idx },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selectedTab == idx) colors.onAccent else colors.subText,
                                    fontSize = 12.sp,
                                    fontWeight = if (selectedTab == idx) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (selectedTab == 0) {
                        QuickBrushFavoritesSection(
                            vm = vm,
                            favoritePresets = favoritePresets,
                            onOpenBrushPanel = {
                                onDismiss()
                                vm.requestUiCommand(UI_CMD_OPEN_BRUSH_PANEL)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    } else {
                        QuickBrushStyleSection(
                            vm = vm,
                            onOpenBrushPanel = null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 3. 底部完成栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${stringResource(R.string.quick_brush_favorites_list)} (${favoritePresets.size})",
                        color = colors.subText,
                        fontSize = 12.sp,
                    )

                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(10.dp))
                            .background(colors.accent)
                            .clickable { onDismiss() }
                            .padding(horizontal = 20.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.quick_action_done),
                            color = colors.onAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickBrushStyleSection(
    vm: PaintViewModel,
    onOpenBrushPanel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 排列方向
        Text(
            text = stringResource(R.string.quick_brush_orientation),
            color = colors.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )

        val isHoriz = vm.quickBrushOrientation == "horizontal"
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                Triple("horizontal", Icons.Rounded.ViewStream, R.string.quick_brush_orientation_horizontal),
                Triple("vertical", Icons.Rounded.ViewColumn, R.string.quick_brush_orientation_vertical),
            ).forEach { (mode, iconVec, labelRes) ->
                val selected = if (mode == "horizontal") isHoriz else !isHoriz
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(Theme.cornerShape(9.dp))
                        .background(if (selected) colors.accent else colors.panelHi)
                        .border(
                            1.dp,
                            if (selected) colors.accent else colors.hairline,
                            Theme.cornerShape(9.dp),
                        )
                        .clickable {
                            vm.quickBrushOrientation = mode
                            vm.persistQuickBrushState()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(
                        imageVector = iconVec,
                        contentDescription = null,
                        tint = if (selected) colors.onAccent else colors.subText,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(labelRes),
                        color = if (selected) colors.onAccent else colors.subText,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        // 最大数量上限卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PaintCornerShape(RevoTheme.corners.md))
                .background(colors.panelHi)
                .border(1.dp, colors.hairline, PaintCornerShape(RevoTheme.corners.md))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.quick_brush_max_length),
                color = colors.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.quick_brush_max_length_desc),
                    color = colors.subText,
                    fontSize = 10.5.sp,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .clip(PaintCornerShape(RevoTheme.corners.sm))
                        .background(colors.panel)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(Theme.cornerShape(6.dp))
                            .clickable(enabled = vm.quickBrushMaxLength > 3) {
                                vm.quickBrushMaxLength--
                                vm.persistQuickBrushState()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Remove,
                            contentDescription = "Decrease",
                            tint = if (vm.quickBrushMaxLength > 3) colors.text else colors.subText.copy(alpha = 0.35f),
                            modifier = Modifier.size(14.dp),
                        )
                    }

                    Text(
                        text = pluralStringResource(R.plurals.quick_brush_count_format, vm.quickBrushMaxLength, vm.quickBrushMaxLength),
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )

                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(Theme.cornerShape(6.dp))
                            .clickable(enabled = vm.quickBrushMaxLength < 16) {
                                vm.quickBrushMaxLength++
                                vm.persistQuickBrushState()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Increase",
                            tint = if (vm.quickBrushMaxLength < 16) colors.text else colors.subText.copy(alpha = 0.35f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                listOf(4, 6, 8, 10, 12).forEach { limit ->
                    val isSel = vm.quickBrushMaxLength == limit
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Theme.cornerShape(7.dp))
                            .background(if (isSel) colors.accent else colors.panel)
                            .clickable {
                                vm.quickBrushMaxLength = limit
                                vm.persistQuickBrushState()
                            }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$limit",
                            color = if (isSel) colors.onAccent else colors.subText,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        // 面板大小滑块卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PaintCornerShape(RevoTheme.corners.md))
                .background(colors.panelHi)
                .border(1.dp, colors.hairline, PaintCornerShape(RevoTheme.corners.md))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.quick_action_ui_scale),
                    color = colors.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                SliderReadout(
                    "${(vm.quickBrushUiScale * 100).toInt()}%", vm.quickBrushUiScale * 100f, 70f..135f, "%", 0,
                ) {
                    vm.quickBrushUiScale = it / 100f
                    vm.persistQuickBrushState()
                }
            }
            RevoSlider(
                value = vm.quickBrushUiScale.coerceIn(0.7f, 1.35f),
                onValueChange = { vm.quickBrushUiScale = it.coerceIn(0.7f, 1.35f) },
                onValueChangeFinished = { vm.persistQuickBrushState() },
                valueRange = 0.7f..1.35f,
                modifier = Modifier.fillMaxWidth().height(20.dp),
            )
        }

        if (onOpenBrushPanel != null) {
            QuickBrushTipBanner(onOpenBrushPanel = onOpenBrushPanel)
        }
    }
}

@Composable
private fun QuickBrushTipBanner(onOpenBrushPanel: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Theme.cornerShape(10.dp))
            .background(colors.accent.copy(alpha = 0.1f))
            .border(1.dp, colors.accent.copy(alpha = 0.25f), Theme.cornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Info,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.quick_brush_add_tip),
            color = colors.text,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        RevoTextButton(onClick = onOpenBrushPanel) {
            Text(stringResource(R.string.quick_brush_open_brush_panel), fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun QuickBrushFavoritesSection(
    vm: PaintViewModel,
    favoritePresets: List<BrushPresetInfo>,
    onOpenBrushPanel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (onOpenBrushPanel != null) {
            QuickBrushTipBanner(onOpenBrushPanel = onOpenBrushPanel)
        }

        if (favoritePresets.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(PaintCornerShape(RevoTheme.corners.md))
                    .background(colors.panelHi.copy(alpha = 0.45f))
                    .border(1.dp, colors.hairline, PaintCornerShape(RevoTheme.corners.md)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = colors.subText.copy(alpha = 0.55f),
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = stringResource(R.string.quick_brush_empty),
                        color = colors.subText,
                        fontSize = 12.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(favoritePresets, key = { _, it -> it.id }) { index, preset ->
                    val isFirst = index == 0
                    val isLast = index == favoritePresets.size - 1
                    Row(
                        modifier = Modifier.reorderableRowMotion(this)
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(10.dp))
                            .background(colors.panelHi)
                            .border(1.dp, colors.hairline, Theme.cornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(colors.panel),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = colors.subText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        val thumbBmp = rememberPresetThumb(preset)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(Theme.cornerShape(7.dp))
                                .background(colors.panel),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = preset.name,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_brush),
                                    contentDescription = preset.name,
                                    tint = colors.icon,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.name,
                                color = colors.text,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = brushCategoryDisplayName(
                                    preset.group.ifBlank { BrushGroupIds.FAVORITE },
                                ),
                                color = colors.subText,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(Theme.cornerShape(6.dp))
                                    .background(if (!isFirst) colors.panel else Color.Transparent)
                                    .clickable(enabled = !isFirst) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val list = favoritePresets.map { it.id }.toMutableList()
                                        val item = list.removeAt(index)
                                        list.add(index - 1, item)
                                        vm.quickBrushOrder = list
                                        vm.persistQuickBrushOrder()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_up),
                                    contentDescription = "Move Up",
                                    tint = if (!isFirst) colors.text else colors.subText.copy(alpha = 0.25f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(Theme.cornerShape(6.dp))
                                    .background(if (!isLast) colors.panel else Color.Transparent)
                                    .clickable(enabled = !isLast) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val list = favoritePresets.map { it.id }.toMutableList()
                                        val item = list.removeAt(index)
                                        list.add(index + 1, item)
                                        vm.quickBrushOrder = list
                                        vm.persistQuickBrushOrder()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_down),
                                    contentDescription = "Move Down",
                                    tint = if (!isLast) colors.text else colors.subText.copy(alpha = 0.25f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }

                            Spacer(Modifier.width(3.dp))

                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(Theme.cornerShape(6.dp))
                                    .background(colors.panel)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        vm.toggleFavoriteBrush(preset.id)
                                        vm.quickBrushOrder = vm.quickBrushOrder - preset.id
                                        vm.persistQuickBrushOrder()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_trash),
                                    contentDescription = "Remove",
                                    tint = Color(0xFFE57373),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
