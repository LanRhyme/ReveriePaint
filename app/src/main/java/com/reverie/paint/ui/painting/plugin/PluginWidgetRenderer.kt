/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetRenderer.kt - 插件受限控件树渲染器 (面板与对话框共用)
 *
 * 只渲染 PluginWidgetTreeParser 校验过的节点; 交互一律回传 (actionId, value) 给宿主,
 * 由宿主按"无状态重入"协议重新调用插件入口换取新树。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.plugin.PluginWidgetButton
import com.reverie.paint.model.plugin.PluginWidgetColor
import com.reverie.paint.model.plugin.PluginWidgetNode
import com.reverie.paint.model.plugin.PluginWidgetSection
import com.reverie.paint.model.plugin.PluginWidgetSelect
import com.reverie.paint.model.plugin.PluginWidgetSlider
import com.reverie.paint.model.plugin.PluginWidgetSpacer
import com.reverie.paint.model.plugin.PluginWidgetText
import com.reverie.paint.model.plugin.PluginWidgetToggle
import com.reverie.paint.model.plugin.PluginWidgetTree
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt

/** 控件交互回调: (控件 id, 新值; button 传 null) */
internal typealias PluginWidgetAction = (String, Any?) -> Unit

@Composable
internal fun PluginWidgetTreeView(
    tree: PluginWidgetTree,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
    vm: PaintViewModel? = null,
    hostTitle: String? = null,
) {
    var colorPickerNode by remember { mutableStateOf<PluginWidgetColor?>(null) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tree.title?.takeIf { it.isNotBlank() && it != hostTitle }?.let { title ->
            Text(
                text = title,
                color = Theme.current.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        tree.items.forEach { node ->
            PluginWidgetNodeView(
                node = node,
                enabled = enabled,
                onAction = onAction,
                onPickColor = { colorNode ->
                    if (vm != null) {
                        colorPickerNode = colorNode
                    } else {
                        onAction(colorNode.id, colorNode.value)
                    }
                },
            )
        }
    }

    val targetColorNode = colorPickerNode
    if (targetColorNode != null && vm != null) {
        FullColorPickerDialog(
            vm = vm,
            title = targetColorNode.label,
            initialColor = parseWidgetColor(targetColorNode.value) ?: Color.Black,
            onColorSelected = { c ->
                val hex = "#%06X".format(c.toArgb() and 0xFFFFFF)
                onAction(targetColorNode.id, hex)
            },
            onDismiss = { colorPickerNode = null },
            allowShadingSphere = false,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginWidgetNodeView(
    node: PluginWidgetNode,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    onPickColor: (PluginWidgetColor) -> Unit,
) {
    val colors = Theme.current
    when (node) {
        is PluginWidgetSection -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = node.label,
                    color = colors.subText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 2.dp),
                )
                node.items.forEach { child ->
                    PluginWidgetNodeView(
                        node = child,
                        enabled = enabled,
                        onAction = onAction,
                        onPickColor = onPickColor,
                    )
                }
            }
        }

        is PluginWidgetText -> {
            Column {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                if (node.value.isNotBlank()) {
                    Text(text = node.value, color = colors.subText, fontSize = 11.sp)
                }
            }
        }

        is PluginWidgetButton -> {
            ReTextButton(
                text = node.label,
                onClick = { onAction(node.id, null) },
                enabled = enabled,
                fontSize = 12.sp,
            )
        }

        is PluginWidgetSlider -> {
            val safeMax = if (node.max > node.min) node.max.toFloat() else node.min.toFloat() + 1f
            var localValue by remember(node.id, node.value) {
                mutableFloatStateOf(node.value.toFloat().coerceIn(node.min.toFloat(), safeMax))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = node.label,
                        color = colors.text,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = formatWidgetNumber(localValue.toDouble()),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                }
                ReSlider(
                    value = localValue,
                    onValue = { v -> localValue = v },
                    valueRange = node.min.toFloat()..safeMax,
                    enabled = enabled,
                    onRelease = {
                        val step = if (node.step > 0.0) node.step else 1.0
                        val steps = ((localValue - node.min) / step).roundToInt()
                        val snapped = (node.min + steps * step).coerceIn(node.min, node.max)
                        localValue = snapped.toFloat()
                        onAction(node.id, snapped)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is PluginWidgetToggle -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (enabled) Modifier.clickable { onAction(node.id, !node.value) }
                        else Modifier,
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = node.label,
                    color = colors.text,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                ReSwitch(
                    checked = node.value,
                    onChecked = { onAction(node.id, it) },
                    enabled = enabled,
                    modifier = Modifier.scale(0.8f),
                )
            }
        }

        is PluginWidgetSelect -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    node.options.forEachIndexed { index, option ->
                        val selected = index == node.value
                        Text(
                            text = option,
                            color = if (selected) colors.onAccent else colors.subText,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(Theme.cornerShape(6.dp))
                                .background(if (selected) colors.accent else colors.panelHi)
                                .then(
                                    if (enabled) Modifier.noRippleClickable { onAction(node.id, index) }
                                    else Modifier,
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        is PluginWidgetColor -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Theme.cornerShape(7.dp))
                    .then(
                        if (enabled) Modifier.clickable { onPickColor(node) }
                        else Modifier,
                    )
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = node.label,
                    color = colors.text,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = node.value, color = colors.subText, fontSize = 11.sp)
                    Spacer(Modifier.width(6.dp))
                    Spacer(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(Theme.cornerShape(5.dp))
                            .background(parseWidgetColor(node.value) ?: Color.Transparent)
                            .border(0.75.dp, colors.hairline, Theme.cornerShape(5.dp)),
                    )
                }
            }
        }

        PluginWidgetSpacer -> Spacer(Modifier.height(6.dp))
    }
}

private fun formatWidgetNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else "%.3f".format(value)

private fun parseWidgetColor(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()
