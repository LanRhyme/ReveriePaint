/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetRenderer.kt - 插件受限控件树渲染器 (面板与对话框共用)
 *
 * 只渲染 PluginWidgetTreeParser 校验过的节点; 交互一律回传 (actionId, value) 给宿主,
 * 由宿主按常驻沙盒/无状态重入协议调用插件入口换取新树。
 */
package com.reverie.paint.ui.painting.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.model.plugin.PluginWidgetBadge
import com.reverie.paint.model.plugin.PluginWidgetButton
import com.reverie.paint.model.plugin.PluginWidgetCanvas
import com.reverie.paint.model.plugin.PluginWidgetCard
import com.reverie.paint.model.plugin.PluginWidgetColor
import com.reverie.paint.model.plugin.PluginWidgetColumn
import com.reverie.paint.model.plugin.PluginWidgetDivider
import com.reverie.paint.model.plugin.PluginWidgetGrid
import com.reverie.paint.model.plugin.PluginWidgetInput
import com.reverie.paint.model.plugin.PluginWidgetNode
import com.reverie.paint.model.plugin.PluginWidgetProgress
import com.reverie.paint.model.plugin.PluginWidgetRow
import com.reverie.paint.model.plugin.PluginWidgetSection
import com.reverie.paint.model.plugin.PluginWidgetSelect
import com.reverie.paint.model.plugin.PluginWidgetSlider
import com.reverie.paint.model.plugin.PluginWidgetSpacer
import com.reverie.paint.model.plugin.PluginWidgetSwatches
import com.reverie.paint.model.plugin.PluginWidgetTabs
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
                vm = vm,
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
    vm: PaintViewModel?,
    onAction: PluginWidgetAction,
    onPickColor: (PluginWidgetColor) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    when (node) {
        is PluginWidgetSection -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                        vm = vm,
                        onAction = onAction,
                        onPickColor = onPickColor,
                    )
                }
            }
        }

        is PluginWidgetRow -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(node.gap.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                node.items.forEach { child ->
                    Box(modifier = if (node.equal) Modifier.weight(1f) else Modifier) {
                        PluginWidgetNodeView(
                            node = child,
                            enabled = enabled,
                            vm = vm,
                            onAction = onAction,
                            onPickColor = onPickColor,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        is PluginWidgetColumn -> {
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(node.gap.dp),
            ) {
                node.items.forEach { child ->
                    PluginWidgetNodeView(
                        node = child,
                        enabled = enabled,
                        vm = vm,
                        onAction = onAction,
                        onPickColor = onPickColor,
                    )
                }
            }
        }

        is PluginWidgetGrid -> {
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(node.gap.dp),
            ) {
                node.items.chunked(node.columns).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(node.gap.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        rowItems.forEach { child ->
                            Box(modifier = Modifier.weight(1f)) {
                                PluginWidgetNodeView(
                                    node = child,
                                    enabled = enabled,
                                    vm = vm,
                                    onAction = onAction,
                                    onPickColor = onPickColor,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        repeat(node.columns - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        is PluginWidgetCard -> {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.panelHi.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                node.title?.takeIf { it.isNotBlank() }?.let { title ->
                    Text(
                        text = title,
                        color = colors.text,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                node.items.forEach { child ->
                    PluginWidgetNodeView(
                        node = child,
                        enabled = enabled,
                        vm = vm,
                        onAction = onAction,
                        onPickColor = onPickColor,
                    )
                }
            }
        }

        is PluginWidgetText -> {
            Column(modifier = modifier) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp)
                if (node.value.isNotBlank()) {
                    Text(text = node.value, color = colors.subText, fontSize = 11.sp)
                }
            }
        }

        is PluginWidgetButton -> {
            when (node.style) {
                "primary" -> ReTextButton(
                    text = node.label,
                    onClick = { onAction(node.id, null) },
                    enabled = enabled,
                    primary = true,
                    fontSize = 12.sp,
                    modifier = modifier,
                )
                "danger" -> ReTextButton(
                    text = node.label,
                    onClick = { onAction(node.id, null) },
                    enabled = enabled,
                    textColor = colors.error,
                    fontSize = 12.sp,
                    modifier = modifier,
                )
                else -> ReTextButton(
                    text = node.label,
                    onClick = { onAction(node.id, null) },
                    enabled = enabled,
                    fontSize = 12.sp,
                    modifier = modifier,
                )
            }
        }

        is PluginWidgetSlider -> {
            val safeMax = if (node.max > node.min) node.max.toFloat() else node.min.toFloat() + 1f
            var localValue by remember(node.id, node.value) {
                mutableFloatStateOf(node.value.toFloat().coerceIn(node.min.toFloat(), safeMax))
            }
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = node.label,
                    color = colors.text,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // 点击区只覆盖标签: ReSwitch 自己处理手势且不消费 down 事件,
                    // 整行 clickable 会让同一次点击既触发开关又触发行, 脚本收到两次同值 action
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (enabled) Modifier.clickable { onAction(node.id, !node.value) }
                            else Modifier,
                        ),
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
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                .clip(RoundedCornerShape(Theme.corners.sm))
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
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.sm))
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
                            .clip(RoundedCornerShape(Theme.corners.xs))
                            .background(parseWidgetColor(node.value) ?: Color.Transparent)
                            .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.xs)),
                    )
                }
            }
        }

        PluginWidgetSpacer -> Spacer(modifier.height(6.dp))

        PluginWidgetDivider -> HorizontalDivider(
            modifier = modifier.fillMaxWidth(),
            thickness = 0.5.dp,
            color = colors.hairline,
        )

        is PluginWidgetInput -> {
            var draft by remember(node.id, node.value) { mutableStateOf(node.value) }
            var inputFocused by remember(node.id) { mutableStateOf(false) }
            if (vm != null && inputFocused) TextInputGuard(vm)
            Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(text = node.label, color = colors.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(colors.panelHi)
                        .border(0.6.dp, colors.hairline, RoundedCornerShape(Theme.corners.sm))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (draft.isEmpty() && node.placeholder.isNotEmpty()) {
                            Text(
                                text = node.placeholder,
                                color = colors.subText.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { if (it.length <= 200) draft = it },
                            enabled = enabled,
                            singleLine = true,
                            textStyle = TextStyle(color = colors.text, fontSize = 12.sp),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (enabled) onAction(node.id, draft)
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { inputFocused = it.isFocused },
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(Theme.corners.xs))
                            .background(colors.accent.copy(alpha = 0.16f))
                            .then(
                                if (enabled) Modifier.clickable { onAction(node.id, draft) }
                                else Modifier,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
        }

        is PluginWidgetProgress -> {
            val frac = node.value.toFloat().coerceIn(0f, 1f)
            val rightText = node.valueText ?: "${(frac * 100f).roundToInt()}%"
            Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    Text(text = rightText, color = colors.subText, fontSize = 11.sp)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(colors.panelHi),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(colors.accent),
                    )
                }
            }
        }

        is PluginWidgetBadge -> {
            val (bg, fg) = when (node.tone) {
                "warning" -> colors.warning.copy(alpha = 0.16f) to colors.warning
                "error" -> colors.error.copy(alpha = 0.16f) to colors.error
                "neutral" -> colors.panelHi to colors.subText
                else -> colors.accent.copy(alpha = 0.16f) to colors.accent
            }
            Row(
                modifier = modifier.fillMaxWidth(),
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
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(Theme.corners.sm))
                        .background(bg)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = node.value,
                        color = fg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is PluginWidgetTabs -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(colors.panelHi)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                node.options.forEachIndexed { idx, opt ->
                    val selected = idx == node.value
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Theme.corners.sm))
                            .background(if (selected) colors.accent else Color.Transparent)
                            .then(
                                if (enabled) Modifier.noRippleClickable { onAction(node.id, idx) }
                                else Modifier,
                            )
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = opt,
                            color = if (selected) colors.onAccent else colors.subText,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        is PluginWidgetSwatches -> {
            Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.label?.let { label ->
                    Text(text = label, color = colors.text, fontSize = 12.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    node.colors.chunked(node.columns).forEachIndexed { rowIdx, rowColors ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            rowColors.forEachIndexed { colIdx, hex ->
                                val idx = rowIdx * node.columns + colIdx
                                val isSel = idx == node.selected
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(22.dp)
                                        .clip(RoundedCornerShape(Theme.corners.sm))
                                        .background(parseWidgetColor(hex) ?: Color.Transparent)
                                        .border(
                                            width = if (isSel) 2.dp else 0.75.dp,
                                            color = if (isSel) colors.accent else colors.hairline,
                                            shape = RoundedCornerShape(Theme.corners.sm),
                                        )
                                        .then(
                                            if (enabled) Modifier.clickable { onAction(node.id, idx) }
                                            else Modifier,
                                        ),
                                )
                            }
                            repeat(node.columns - rowColors.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        is PluginWidgetCanvas -> {
            PluginWidgetCanvasView(
                node = node,
                enabled = enabled,
                onAction = onAction,
                modifier = modifier,
            )
        }
    }
}

private fun formatWidgetNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else "%.3f".format(value)

private fun parseWidgetColor(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}.getOrNull()
