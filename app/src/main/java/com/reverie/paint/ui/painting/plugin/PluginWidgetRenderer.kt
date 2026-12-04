/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetRenderer.kt - 插件受限控件树渲染器 (面板与对话框共用)
 *
 * 只渲染 PluginWidgetTreeParser 校验过的节点; 交互一律回传 (actionId, value) 给宿主,
 * 由宿主按"无状态重入"协议重新调用插件入口换取新树。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.Theme

/** 控件交互回调: (控件 id, 新值; button 传 null) */
internal typealias PluginWidgetAction = (String, Any?) -> Unit

@Composable
internal fun PluginWidgetTreeView(
    tree: PluginWidgetTree,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tree.title?.takeIf { it.isNotBlank() }?.let { title ->
            Text(
                text = title,
                color = Theme.current.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        tree.items.forEach { node ->
            PluginWidgetNodeView(node = node, enabled = enabled, onAction = onAction)
        }
    }
}

@Composable
private fun PluginWidgetNodeView(
    node: PluginWidgetNode,
    enabled: Boolean,
    onAction: PluginWidgetAction,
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
                    PluginWidgetNodeView(node = child, enabled = enabled, onAction = onAction)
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
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = node.label, color = colors.text, fontSize = 12.sp)
                    Text(
                        text = formatWidgetNumber(node.value),
                        color = colors.subText,
                        fontSize = 11.sp,
                    )
                }
                Slider(
                    value = node.value.toFloat(),
                    onValueChange = { v ->
                        // step 吸附: 避免拖动时下发一堆中间值
                        val steps = ((v - node.min) / node.step).toInt()
                        val snapped = (node.min + steps * node.step).coerceIn(node.min, node.max)
                        onAction(node.id, snapped)
                    },
                    valueRange = node.min.toFloat()..node.max.toFloat(),
                    enabled = enabled,
                )
            }
        }

        is PluginWidgetToggle -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                Switch(
                    checked = node.value,
                    onCheckedChange = { onAction(node.id, it) },
                    enabled = enabled,
                )
            }
        }

        is PluginWidgetSelect -> {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    node.options.forEachIndexed { index, option ->
                        val selected = index == node.value
                        Text(
                            text = option,
                            color = if (selected) colors.accentHi else colors.subText,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(Theme.cornerShape(6.dp))
                                .background(if (selected) colors.accent.copy(alpha = 0.22f) else colors.panelHi)
                                .then(
                                    if (enabled) Modifier.noRippleClickable { onAction(node.id, index) }
                                    else Modifier,
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        is PluginWidgetColor -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(Theme.cornerShape(5.dp))
                            .background(parseWidgetColor(node.value) ?: Color.Transparent)
                            .then(
                                if (enabled) Modifier.noRippleClickable { onAction(node.id, node.value) }
                                else Modifier,
                            ),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text = node.value, color = colors.subText, fontSize = 11.sp)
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
