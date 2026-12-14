/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetExtendedRenderer.kt - 插件控件树 12 种进阶与绘图组件渲染器
 */
package com.reverie.paint.ui.painting.plugin

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.plugin.PluginRepository
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.plugin.PluginWidgetAngle
import com.reverie.paint.model.plugin.PluginWidgetCallout
import com.reverie.paint.model.plugin.PluginWidgetChips
import com.reverie.paint.model.plugin.PluginWidgetCollapsible
import com.reverie.paint.model.plugin.PluginWidgetColor
import com.reverie.paint.model.plugin.PluginWidgetCurve
import com.reverie.paint.model.plugin.PluginWidgetDropdown
import com.reverie.paint.model.plugin.PluginWidgetIconButton
import com.reverie.paint.model.plugin.PluginWidgetKv
import com.reverie.paint.model.plugin.PluginWidgetRangeSlider
import com.reverie.paint.model.plugin.PluginWidgetStat
import com.reverie.paint.model.plugin.PluginWidgetStepper
import com.reverie.paint.model.plugin.PluginWidgetTextarea
import com.reverie.paint.model.plugin.PluginWidgetTreeParser
import com.reverie.paint.ui.components.ReChevronIcon
import com.reverie.paint.ui.components.ReChip
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

private val BUILTIN_WIDGET_ICONS: Map<String, Int> = mapOf(
    "brush" to R.drawable.ic_brush,
    "eraser" to R.drawable.ic_eraser,
    "palette" to R.drawable.ic_palette,
    "layers" to R.drawable.ic_layers,
    "sliders" to R.drawable.ic_sliders,
    "eye" to R.drawable.ic_eye,
    "eye_off" to R.drawable.ic_eye_off,
    "lock" to R.drawable.ic_lock,
    "lock_open" to R.drawable.ic_lock_open,
    "undo" to R.drawable.ic_undo,
    "redo" to R.drawable.ic_redo,
    "plus" to R.drawable.ic_plus,
    "minus" to R.drawable.ic_minus,
    "trash" to R.drawable.ic_trash,
    "copy" to R.drawable.ic_copy,
    "paste" to R.drawable.ic_paste,
    "cut" to R.drawable.ic_cut,
    "save" to R.drawable.ic_save,
    "export" to R.drawable.ic_export,
    "import" to R.drawable.ic_import,
    "refresh" to R.drawable.ic_refresh,
    "search" to R.drawable.ic_search,
    "settings" to R.drawable.ic_settings,
    "star" to R.drawable.ic_star,
    "heart" to R.drawable.ic_heart,
    "check" to R.drawable.ic_check,
    "x" to R.drawable.ic_x,
    "arrow_up" to R.drawable.ic_arrow_up,
    "arrow_down" to R.drawable.ic_arrow_down,
    "arrow_left" to R.drawable.ic_arrow_left,
    "rotate_cw" to R.drawable.ic_rotate_cw,
    "rotate_ccw" to R.drawable.ic_rotate_ccw,
    "flip_h" to R.drawable.ic_flip_h,
    "flip_v" to R.drawable.ic_flip_v,
    "move" to R.drawable.ic_move,
    "crop" to R.drawable.ic_crop,
    "select" to R.drawable.ic_select,
    "lasso" to R.drawable.ic_lasso,
    "magicwand" to R.drawable.ic_magicwand,
    "fill" to R.drawable.ic_fill,
    "gradient" to R.drawable.ic_gradient,
    "picker" to R.drawable.ic_picker,
    "droplet" to R.drawable.ic_droplet,
    "text" to R.drawable.ic_text,
    "image" to R.drawable.ic_image,
    "shapes" to R.drawable.ic_shapes,
    "grid" to R.drawable.ic_grid,
    "plugin" to R.drawable.ic_plugin,
    "play" to R.drawable.ic_play,
    "pause" to R.drawable.ic_pause,
    "contrast" to R.drawable.ic_contrast,
    "info_circle" to R.drawable.ic_info_circle,
    "alert_triangle" to R.drawable.ic_alert_triangle,
    "help_circle" to R.drawable.ic_help_circle,
)

private fun quantizeToStep(raw: Double, min: Double, max: Double, step: Double): Double {
    val clamped = raw.coerceIn(min, max)
    if (step <= 0.0) return clamped
    val steps = round((clamped - min) / step)
    return (min + steps * step).coerceIn(min, max)
}

private fun formatCompactNumber(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString()
    else "%.2f".format(v).trimEnd('0').trimEnd('.')

@Composable
internal fun PluginWidgetStepperView(
    node: PluginWidgetStepper,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val unitSuffix = node.unit?.let { " $it" }.orEmpty()
    val decEnabled = enabled && node.value - 1e-9 > node.min
    val incEnabled = enabled && node.value + 1e-9 < node.max

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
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
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(Theme.corners.sm))
                .background(colors.panelHi)
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.panel)
                    .then(
                        if (decEnabled) Modifier.clickable {
                            onAction(node.id, quantizeToStep(node.value - node.step, node.min, node.max, node.step))
                        } else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_minus),
                    contentDescription = null,
                    tint = if (decEnabled) colors.text else colors.subText.copy(alpha = 0.4f),
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = formatCompactNumber(node.value) + unitSuffix,
                color = colors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.panel)
                    .then(
                        if (incEnabled) Modifier.clickable {
                            onAction(node.id, quantizeToStep(node.value + node.step, node.min, node.max, node.step))
                        } else Modifier,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_plus),
                    contentDescription = null,
                    tint = if (incEnabled) colors.text else colors.subText.copy(alpha = 0.4f),
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
internal fun PluginWidgetRangeSliderView(
    node: PluginWidgetRangeSlider,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var dragLow by remember(node.id, node.low, node.high) { mutableDoubleStateOf(node.low) }
    var dragHigh by remember(node.id, node.low, node.high) { mutableDoubleStateOf(node.high) }
    var activeThumb by remember(node.id) { mutableStateOf<Int?>(null) }

    val shownLow = if (activeThumb != null) dragLow else node.low
    val shownHigh = if (activeThumb != null) dragHigh else node.high
    val unitSuffix = node.unit?.let { " $it" }.orEmpty()
    val span = (node.max - node.min).coerceAtLeast(1e-6)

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
            Text(
                text = "${formatCompactNumber(shownLow)} – ${formatCompactNumber(shownHigh)}$unitSuffix",
                color = colors.subText,
                fontSize = 11.sp,
            )
        }
        val trackBg = colors.panelHi
        val activeColor = colors.accent
        val thumbBorder = colors.bg
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .then(
                    if (enabled) {
                        Modifier.pointerInput(node.id, node.min, node.max, node.step) {
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val pad = 9.dp.toPx()
                                    val innerW = (w - pad * 2f).coerceAtLeast(1f)
                                    val fLow = ((shownLow - node.min) / span).toFloat()
                                    val fHigh = ((shownHigh - node.min) / span).toFloat()
                                    val xLow = pad + fLow * innerW
                                    val xHigh = pad + fHigh * innerW
                                    activeThumb = if (kotlin.math.abs(pos.x - xLow) <= kotlin.math.abs(pos.x - xHigh)) 0 else 1
                                    dragLow = node.low
                                    dragHigh = node.high
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val pad = 9.dp.toPx()
                                    val innerW = (w - pad * 2f).coerceAtLeast(1f)
                                    val frac = ((change.position.x - pad) / innerW).coerceIn(0f, 1f)
                                    val raw = quantizeToStep(node.min + frac * span, node.min, node.max, node.step)
                                    if (activeThumb == 0) {
                                        dragLow = raw.coerceAtMost(dragHigh)
                                    } else {
                                        dragHigh = raw.coerceAtLeast(dragLow)
                                    }
                                },
                                onDragEnd = {
                                    val lowOut = dragLow
                                    val highOut = dragHigh
                                    activeThumb = null
                                    onAction(
                                        node.id,
                                        JSONObject().put("low", lowOut).put("high", highOut),
                                    )
                                },
                                onDragCancel = { activeThumb = null },
                            )
                        }
                    } else Modifier,
                ),
        ) {
            val pad = 9.dp.toPx()
            val innerW = (size.width - pad * 2f).coerceAtLeast(1f)
            val cy = size.height / 2f
            val fLow = ((shownLow - node.min) / span).toFloat().coerceIn(0f, 1f)
            val fHigh = ((shownHigh - node.min) / span).toFloat().coerceIn(fLow, 1f)
            val xLow = pad + fLow * innerW
            val xHigh = pad + fHigh * innerW
            drawLine(trackBg, Offset(pad, cy), Offset(size.width - pad, cy), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            drawLine(activeColor, Offset(xLow, cy), Offset(xHigh, cy), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(thumbBorder, radius = 8.dp.toPx(), center = Offset(xLow, cy))
            drawCircle(activeColor, radius = 6.dp.toPx(), center = Offset(xLow, cy))
            drawCircle(thumbBorder, radius = 8.dp.toPx(), center = Offset(xHigh, cy))
            drawCircle(activeColor, radius = 6.dp.toPx(), center = Offset(xHigh, cy))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginWidgetChipsView(
    node: PluginWidgetChips,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val selSet = remember(node.selected) { node.selected.toSet() }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        node.label?.let { label ->
            Text(text = label, color = colors.text, fontSize = 12.sp)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            node.options.forEachIndexed { idx, option ->
                val isSel = idx in selSet
                ReChip(
                    text = option,
                    selected = isSel,
                    onTap = {
                        if (!enabled) return@ReChip
                        val nextList = if (node.multi) {
                            val next = if (isSel) node.selected - idx else (node.selected + idx).distinct().sorted()
                            next
                        } else {
                            if (isSel) emptyList() else listOf(idx)
                        }
                        val arr = JSONArray()
                        nextList.forEach { arr.put(it) }
                        onAction(node.id, arr)
                    },
                )
            }
        }
    }
}

@Composable
internal fun PluginWidgetDropdownView(
    node: PluginWidgetDropdown,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var expanded by remember(node.id) { mutableStateOf(false) }
    val selectedText = node.options.getOrNull(node.value).orEmpty()

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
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
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(colors.panelHi)
                    .then(if (enabled) Modifier.clickable { expanded = true } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = selectedText,
                    color = if (enabled) colors.text else colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ReChevronIcon(expanded = expanded, size = 12.dp)
            }
            ReDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                node.options.forEachIndexed { idx, opt ->
                    ReDropdownMenuItem(
                        text = opt,
                        selected = idx == node.value,
                        onClick = {
                            expanded = false
                            if (enabled) onAction(node.id, idx)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginWidgetCollapsibleView(
    node: PluginWidgetCollapsible,
    enabled: Boolean,
    vm: PaintViewModel?,
    onAction: PluginWidgetAction,
    onPickColor: (PluginWidgetColor) -> Unit,
    pluginId: String?,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var localExpanded by remember(node.id ?: node.title, node.expanded) { mutableStateOf(node.expanded) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val next = !localExpanded
                    localExpanded = next
                    val id = node.id
                    if (id != null && enabled) {
                        onAction(id, next)
                    }
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = node.title,
                color = colors.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ReChevronIcon(expanded = localExpanded, size = 13.dp)
        }
        AnimatedVisibility(
            visible = localExpanded,
            enter = if (Motion.currentSpeed == UiAnimationSpeed.OFF) EnterTransition.None else Motion.expandEnter(),
            exit = if (Motion.currentSpeed == UiAnimationSpeed.OFF) ExitTransition.None else Motion.collapseExit(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                node.items.forEach { child ->
                    PluginWidgetNodeView(
                        node = child,
                        enabled = enabled,
                        vm = vm,
                        onAction = onAction,
                        onPickColor = onPickColor,
                        pluginId = pluginId,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginWidgetCalloutView(
    node: PluginWidgetCallout,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val (tint, iconRes) = when (node.tone) {
        "success" -> Color(0xFF4CAF50) to R.drawable.ic_circle_check
        "warning" -> colors.warning to R.drawable.ic_alert_triangle
        "error" -> colors.error to R.drawable.ic_alert_triangle
        else -> colors.accent to R.drawable.ic_info_circle
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(tint.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.padding(top = 1.dp).size(15.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            node.title?.takeIf { it.isNotBlank() }?.let { title ->
                Text(
                    text = title,
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = node.text,
                color = colors.text.copy(alpha = 0.9f),
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
internal fun PluginWidgetStatView(
    node: PluginWidgetStat,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val valueTint = when (node.tone) {
        "accent" -> colors.accent
        "success" -> Color(0xFF4CAF50)
        "warning" -> colors.warning
        "error" -> colors.error
        else -> colors.text
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = node.label,
            color = colors.subText,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = node.value,
                color = valueTint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            node.delta?.takeIf { it.isNotBlank() }?.let { d ->
                Text(
                    text = d,
                    color = colors.subText,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun PluginWidgetKvView(
    node: PluginWidgetKv,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Theme.corners.md))
            .background(colors.panelHi.copy(alpha = 0.4f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        node.items.forEach { (k, v) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = k,
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(0.45f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = v,
                    color = colors.text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun PluginWidgetTextareaView(
    node: PluginWidgetTextarea,
    enabled: Boolean,
    vm: PaintViewModel?,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var draft by remember(node.id, node.value) { mutableStateOf(node.value) }
    var focused by remember(node.id) { mutableStateOf(false) }
    if (focused && vm != null) TextInputGuard(vm)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = node.label, color = colors.text, fontSize = 12.sp)
            if (draft != node.value && enabled) {
                ReTextButton(
                    text = stringResource(R.string.confirm),
                    onClick = { onAction(node.id, draft) },
                    primary = true,
                    fontSize = 11.sp,
                )
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= node.maxLength) draft = it },
            enabled = enabled,
            singleLine = false,
            minLines = node.lines,
            maxLines = node.lines + 2,
            placeholder = if (node.placeholder.isNotBlank()) {
                { Text(node.placeholder, color = colors.subText, fontSize = 12.sp) }
            } else null,
            textStyle = TextStyle(color = colors.text, fontSize = 12.sp),
            shape = RoundedCornerShape(Theme.corners.sm),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.hairline,
                focusedContainerColor = colors.panelHi.copy(alpha = 0.45f),
                unfocusedContainerColor = colors.panelHi.copy(alpha = 0.3f),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { st ->
                    val prev = focused
                    focused = st.isFocused
                    if (prev && !st.isFocused && draft != node.value && enabled) {
                        onAction(node.id, draft)
                    }
                },
        )
    }
}

@Composable
internal fun PluginWidgetIconButtonView(
    node: PluginWidgetIconButton,
    enabled: Boolean,
    vm: PaintViewModel?,
    pluginId: String?,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val pkgRelPath = remember(node.icon) {
        if (node.icon.startsWith("pkg:")) node.icon.removePrefix("pkg:") else null
    }
    var pkgBitmap by remember(pluginId, pkgRelPath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(pluginId, pkgRelPath) {
        if (pkgRelPath == null || vm == null || pluginId == null) {
            pkgBitmap = null
            return@LaunchedEffect
        }
        val plugin = vm.installedPlugins.firstOrNull { it.id == pluginId }
        pkgBitmap = if (plugin != null) {
            withContext(Dispatchers.IO) { PluginRepository.loadIconFromPath(plugin, pkgRelPath, 64) }
        } else null
    }

    val (bg, fg) = when {
        node.active -> colors.accent.copy(alpha = 0.22f) to colors.accent
        node.style == "primary" -> colors.accent to colors.onAccent
        node.style == "danger" -> colors.error.copy(alpha = 0.14f) to colors.error
        else -> colors.panelHi to colors.text
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(Theme.corners.sm))
            .background(bg)
            .then(if (enabled) Modifier.clickable { onAction(node.id, null) } else Modifier)
            .padding(horizontal = if (node.label != null) 10.dp else 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val bmp = pkgBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = node.label,
                modifier = Modifier.size(16.dp),
            )
        } else {
            val iconRes = BUILTIN_WIDGET_ICONS[node.icon] ?: R.drawable.ic_plugin
            Icon(
                painter = painterResource(iconRes),
                contentDescription = node.label,
                tint = fg,
                modifier = Modifier.size(16.dp),
            )
        }
        node.label?.let { label ->
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = fg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun PluginWidgetCurveView(
    node: PluginWidgetCurve,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var dragPoints by remember(node.id, node.points) { mutableStateOf(node.points) }
    var activeIndex by remember(node.id) { mutableStateOf<Int?>(null) }
    val shownPoints = if (activeIndex != null) dragPoints else node.points

    fun emitPoints(pts: List<Pair<Double, Double>>) {
        val arr = JSONArray()
        pts.forEach { (x, y) ->
            arr.put(JSONArray().put(x).put(y))
        }
        onAction(node.id, arr)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        node.label?.let { label ->
            Text(text = label, color = colors.text, fontSize = 12.sp)
        }
        val gridColor = colors.hairline.copy(alpha = 0.5f)
        val lineColor = colors.accent
        val nodeBg = colors.bg
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(node.height.dp)
                .clip(RoundedCornerShape(Theme.corners.md))
                .background(colors.panelHi.copy(alpha = 0.65f))
                .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.md))
                .then(
                    if (enabled) {
                        Modifier
                            .pointerInput(node.id, node.points) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val nx = (pos.x / w).coerceIn(0f, 1f).toDouble()
                                        val ny = (1f - pos.y / h).coerceIn(0f, 1f).toDouble()
                                        val hitIdx = shownPoints.indexOfFirst { (px, py) ->
                                            hypot(px * w - pos.x, (1.0 - py) * h - pos.y) < 18.dp.toPx()
                                        }
                                        if (hitIdx < 0 && shownPoints.size < PluginWidgetTreeParser.MAX_CURVE_POINTS) {
                                            if (shownPoints.none { kotlin.math.abs(it.first - nx) < 0.025 }) {
                                                val inserted = (shownPoints + (nx to ny)).sortedBy { it.first }
                                                dragPoints = inserted
                                                emitPoints(inserted)
                                            }
                                        }
                                    },
                                    onDoubleTap = { pos ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val hitIdx = shownPoints.indexOfFirst { (px, py) ->
                                            hypot(px * w - pos.x, (1.0 - py) * h - pos.y) < 18.dp.toPx()
                                        }
                                        if (hitIdx in 1 until (shownPoints.size - 1)) {
                                            val removed = shownPoints.toMutableList().apply { removeAt(hitIdx) }
                                            dragPoints = removed
                                            emitPoints(removed)
                                        }
                                    },
                                )
                            }
                            .pointerInput(node.id, node.points) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val nearest = shownPoints.indices.minByOrNull { idx ->
                                            val (px, py) = shownPoints[idx]
                                            hypot(px * w - start.x, (1.0 - py) * h - start.y)
                                        }
                                        if (nearest != null) {
                                            val (px, py) = shownPoints[nearest]
                                            if (hypot(px * w - start.x, (1.0 - py) * h - start.y) <= 28.dp.toPx()) {
                                                dragPoints = node.points
                                                activeIndex = nearest
                                            }
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val idx = activeIndex ?: return@detectDragGestures
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val minX = if (idx == 0) 0.0 else dragPoints[idx - 1].first + 0.015
                                        val maxX = if (idx == dragPoints.lastIndex) 1.0 else dragPoints[idx + 1].first - 0.015
                                        val nx = (change.position.x / w).toDouble().coerceIn(minX, maxX.coerceAtLeast(minX))
                                        val ny = (1f - change.position.y / h).toDouble().coerceIn(0.0, 1.0)
                                        dragPoints = dragPoints.toMutableList().apply { set(idx, nx to ny) }
                                    },
                                    onDragEnd = {
                                        if (activeIndex != null) {
                                            val out = dragPoints
                                            activeIndex = null
                                            emitPoints(out)
                                        }
                                    },
                                    onDragCancel = { activeIndex = null },
                                )
                            }
                    } else Modifier,
                ),
        ) {
            val w = size.width
            val h = size.height
            for (step in 1..3) {
                val frac = step / 4f
                drawLine(gridColor, Offset(w * frac, 0f), Offset(w * frac, h), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(0f, h * frac), Offset(w, h * frac), strokeWidth = 1.dp.toPx())
            }
            if (shownPoints.size >= 2) {
                val path = Path()
                val samples = 64
                for (i in 0..samples) {
                    val tx = i / samples.toDouble()
                    val ty = evaluateMonotoneCurve(shownPoints, tx).coerceIn(0.0, 1.0)
                    val px = (tx * w).toFloat()
                    val py = ((1.0 - ty) * h).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path, color = lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            shownPoints.forEach { (px, py) ->
                val center = Offset((px * w).toFloat(), ((1.0 - py) * h).toFloat())
                drawCircle(nodeBg, radius = 5.5.dp.toPx(), center = center)
                drawCircle(lineColor, radius = 4.dp.toPx(), center = center)
            }
        }
    }
}

private fun evaluateMonotoneCurve(points: List<Pair<Double, Double>>, x: Double): Double {
    if (x <= points.first().first) return points.first().second
    if (x >= points.last().first) return points.last().second
    var idx = 0
    while (idx < points.size - 2 && x > points[idx + 1].first) idx++
    val (x0, y0) = points[idx]
    val (x1, y1) = points[idx + 1]
    val dx = (x1 - x0).coerceAtLeast(1e-6)
    val t = ((x - x0) / dx).coerceIn(0.0, 1.0)
    // 平滑 Hermite 插值 (保持曲线连续手感)
    val s = t * t * (3.0 - 2.0 * t)
    return y0 + (y1 - y0) * s
}

@Composable
internal fun PluginWidgetAngleView(
    node: PluginWidgetAngle,
    enabled: Boolean,
    onAction: PluginWidgetAction,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var dragAngle by remember(node.id, node.value) { mutableDoubleStateOf(node.value) }
    var isDragging by remember(node.id) { mutableStateOf(false) }
    val shown = if (isDragging) dragAngle else node.value

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = node.label,
            color = colors.text,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${formatCompactNumber(shown)}°",
                color = colors.subText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            val ringColor = colors.hairline
            val accentColor = colors.accent
            val fillBg = colors.panelHi
            Canvas(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .then(
                        if (enabled) {
                            Modifier.pointerInput(node.id, node.step) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        isDragging = true
                                        val cx = size.width / 2f
                                        val cy = size.height / 2f
                                        val rawDeg = ((atan2(start.y - cy, start.x - cx) * 180.0 / PI) + 360.0) % 360.0
                                        dragAngle = quantizeToStep(rawDeg, 0.0, 360.0, node.step)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val cx = size.width / 2f
                                        val cy = size.height / 2f
                                        val rawDeg = ((atan2(change.position.y - cy, change.position.x - cx) * 180.0 / PI) + 360.0) % 360.0
                                        dragAngle = quantizeToStep(rawDeg, 0.0, 360.0, node.step)
                                    },
                                    onDragEnd = {
                                        val out = dragAngle
                                        isDragging = false
                                        onAction(node.id, out)
                                    },
                                    onDragCancel = { isDragging = false },
                                )
                            }
                        } else Modifier,
                    ),
            ) {
                val r = size.minDimension / 2f - 3.dp.toPx()
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(fillBg, radius = r, center = center)
                drawCircle(ringColor, radius = r, center = center, style = Stroke(width = 1.5.dp.toPx()))
                val rad = shown * PI / 180.0
                val end = Offset(
                    center.x + (cos(rad) * r * 0.78).toFloat(),
                    center.y + (sin(rad) * r * 0.78).toFloat(),
                )
                drawLine(accentColor, center, end, strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(accentColor, radius = 2.5.dp.toPx(), center = center)
            }
        }
    }
}
