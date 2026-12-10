/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * DeclarativePluginForm.kt - 按 PluginParamSchema 渲染莫兰迪风格声明式参数表单
 *
 * 插件不能自绘 UI: 宿主统一渲染 FloatSlider/IntSlider/Toggle/Color/Select/Point2D 六种控件
 * 值变更经 vm.updatePluginFormValue 钳制 + 防抖落盘, 关闭表单立即冲刷
 */
package com.reverie.paint.ui.painting.plugin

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.closePluginForm
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginFormPluginId
import com.reverie.paint.core.pluginFormSchema
import com.reverie.paint.core.pluginFormValues
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.resetPluginFormValues
import com.reverie.paint.core.updatePluginFormValue
import com.reverie.paint.model.plugin.PluginParamDef
import com.reverie.paint.model.plugin.PluginParamSchema
import com.reverie.paint.model.plugin.PluginParamValue
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.home.SettingCardBox
import com.reverie.paint.ui.home.SettingDropdownGroupItem
import com.reverie.paint.ui.home.SettingSliderGroupItem
import com.reverie.paint.ui.home.SettingSwitchGroupItem
import com.reverie.paint.ui.home.settingGroupShape
import com.reverie.paint.ui.painting.panels.FullColorPickerDialog
import com.reverie.paint.ui.painting.panels.ToolFloatSlider
import com.reverie.paint.ui.theme.Theme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 插件参数表单对话框 (管理页「调整参数」入口)
 */
@Composable
internal fun PluginParamFormDialog(vm: PaintViewModel) {
    val pluginId = vm.pluginFormPluginId ?: return
    val plugin = vm.installedPlugins.find { it.id == pluginId } ?: return
    val schema = vm.pluginFormSchema
    val values = vm.pluginFormValues
    val localized = vm.pluginTexts[pluginId]
    val colors = Theme.current
    var colorPickerKey by remember { mutableStateOf<String?>(null) }

    val displayName = localized?.name ?: plugin.displayName

    ReDialogSurface(
        onDismissRequest = { vm.closePluginForm() },
        maxWidth = 420.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = displayName,
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            if (schema.params.isNotEmpty()) {
                ReTextButton(
                    text = stringResource(R.string.reset),
                    onClick = { vm.resetPluginFormValues() },
                    fontSize = 13.sp,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (schema.params.isEmpty()) {
            Text(
                text = stringResource(R.string.plugin_no_params),
                color = colors.subText,
                fontSize = 13.sp,
            )
        } else {
            PluginParamControlList(
                vm = vm,
                schema = schema,
                values = values,
                paramLabels = localized?.paramLabels,
                optionLabels = localized?.optionLabels,
                onPickColor = { colorPickerKey = it },
                onValueChange = { k, v -> vm.updatePluginFormValue(k, v) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ReTextButton(
                text = stringResource(R.string.close),
                onClick = { vm.closePluginForm() },
                primary = true,
                fontSize = 14.sp,
            )
        }
    }

    val pickerKey = colorPickerKey
    if (pickerKey != null) {
        val def = schema.byKey[pickerKey] as? PluginParamDef.Color
        if (def != null) {
            val current = (values[pickerKey] as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            FullColorPickerDialog(
                vm = vm,
                title = localized?.paramLabels?.get(def.key) ?: def.label,
                initialColor = Color(current),
                onColorSelected = { c ->
                    vm.updatePluginFormValue(pickerKey, PluginParamValue.ColorVal(c.toArgb()))
                },
                onDismiss = { colorPickerKey = null },
                allowShadingSphere = false,
            )
        } else {
            colorPickerKey = null
        }
    }
}

/**
 * 可复用控件列表 (参数表单对话框与插件滤镜面板共用)
 */
@Composable
internal fun PluginParamControlList(
    vm: PaintViewModel,
    schema: PluginParamSchema,
    values: Map<String, PluginParamValue>,
    paramLabels: Map<String, String>?,
    optionLabels: Map<String, Map<String, String>>?,
    onPickColor: (String) -> Unit,
    onValueChange: (String, PluginParamValue) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        schema.params.forEachIndexed { index, def ->
            PluginParamControl(
                vm = vm,
                def = def,
                value = values[def.key] ?: def.defaultValue(),
                label = paramLabels?.get(def.key) ?: def.label,
                optionLabels = optionLabels?.get(def.key),
                shape = settingGroupShape(index, schema.params.size),
                onPickColor = { onPickColor(def.key) },
                onValueChange = onValueChange,
            )
        }
    }
}

@Composable
private fun PluginParamControl(
    vm: PaintViewModel,
    def: PluginParamDef,
    value: PluginParamValue,
    label: String,
    optionLabels: Map<String, String>?,
    shape: RoundedCornerShape,
    onPickColor: () -> Unit,
    onValueChange: (String, PluginParamValue) -> Unit,
) {
    val colors = Theme.current
    when (def) {
        is PluginParamDef.FloatSlider -> {
            val v = (value as? PluginParamValue.FloatVal)?.value ?: def.default
            val fraction = if (def.max > def.min) (v - def.min) / (def.max - def.min) else 0f
            SettingSliderGroupItem(
                title = label,
                valueText = formatFloat(v, def.step),
                sliderFraction = fraction,
                shape = shape,
            ) { f ->
                onValueChange(def.key, PluginParamValue.FloatVal(def.min + f * (def.max - def.min)))
            }
        }

        is PluginParamDef.IntSlider -> {
            val v = (value as? PluginParamValue.IntVal)?.value ?: def.default
            val fraction = if (def.max > def.min) (v - def.min).toFloat() / (def.max - def.min) else 0f
            SettingSliderGroupItem(
                title = label,
                valueText = v.toString(),
                sliderFraction = fraction,
                shape = shape,
            ) { f ->
                val raw = (def.min + f * (def.max - def.min)).roundToInt()
                onValueChange(def.key, PluginParamValue.IntVal(raw))
            }
        }

        is PluginParamDef.Toggle -> {
            val checked = (value as? PluginParamValue.BoolVal)?.value ?: def.default
            SettingSwitchGroupItem(
                title = label,
                checked = checked,
                shape = shape,
            ) { onValueChange(def.key, PluginParamValue.BoolVal(it)) }
        }

        is PluginParamDef.Color -> {
            val argb = (value as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
            SettingCardBox(shape = shape, onClick = onPickColor) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "#%06X".format(argb and 0xFFFFFF),
                            color = colors.subText,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(Theme.corners.sm))
                                .background(Color(argb))
                                .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.sm)),
                        )
                    }
                }
            }
        }

        is PluginParamDef.Select -> {
            val selected = (value as? PluginParamValue.SelectVal)?.value ?: def.default
            val labels = def.options.map { opt -> optionLabels?.get(opt.value) ?: opt.label }
            val currentText = def.options.firstOrNull { it.value == selected }
                ?.let { optionLabels?.get(it.value) ?: it.label }
                ?: labels.firstOrNull().orEmpty()
            SettingDropdownGroupItem(
                title = label,
                currentText = currentText,
                options = labels,
                shape = shape,
            ) { idx ->
                def.options.getOrNull(idx)?.let {
                    onValueChange(def.key, PluginParamValue.SelectVal(it.value))
                }
            }
        }

        is PluginParamDef.Point2D -> {
            val point = value as? PluginParamValue.PointVal
            PluginPointPad(
                label = label,
                x = point?.x ?: def.defaultX,
                y = point?.y ?: def.defaultY,
                minX = def.minX,
                maxX = def.maxX,
                minY = def.minY,
                maxY = def.maxY,
                shape = shape,
            ) { nx, ny ->
                onValueChange(def.key, PluginParamValue.PointVal(nx, ny))
            }
        }
    }
}

/**
 * Point2D 控件: 可拖拽/点按的二维选点板 (归一化坐标, y 轴向下与画布纹理坐标一致)
 */
@Composable
private fun PluginPointPad(
    label: String,
    x: Float,
    y: Float,
    minX: Float,
    maxX: Float,
    minY: Float,
    maxY: Float,
    shape: RoundedCornerShape,
    onChange: (Float, Float) -> Unit,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val nx = if (maxX > minX) ((x - minX) / (maxX - minX)).coerceIn(0f, 1f) else 0.5f
    val ny = if (maxY > minY) ((y - minY) / (maxY - minY)).coerceIn(0f, 1f) else 0.5f
    val knobPx = with(density) { 18.dp.roundToPx() }

    fun emit(px: Float, py: Float) {
        if (size.width <= 0 || size.height <= 0) return
        val fx = (px / size.width).coerceIn(0f, 1f)
        val fy = (py / size.height).coerceIn(0f, 1f)
        onChange(minX + fx * (maxX - minX), minY + fy * (maxY - minY))
    }

    SettingCardBox(shape = shape) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    color = colors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = String.format(Locale.US, "%.2f, %.2f", x, y),
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .background(colors.panelHi)
                    .onSizeChanged { size = it }
                    .pointerInput(minX, maxX, minY, maxY) {
                        detectTapGestures { off -> emit(off.x, off.y) }
                    }
                    .pointerInput(minX, maxX, minY, maxY) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            emit(change.position.x, change.position.y)
                        }
                    },
            ) {
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                    val grid = colors.gridLine
                    for (f in listOf(0.25f, 0.5f, 0.75f)) {
                        drawLine(
                            color = grid,
                            start = androidx.compose.ui.geometry.Offset(size.width * f, 0f),
                            end = androidx.compose.ui.geometry.Offset(size.width * f, size.height.toFloat()),
                            strokeWidth = 1f,
                        )
                        drawLine(
                            color = grid,
                            start = androidx.compose.ui.geometry.Offset(0f, size.height * f),
                            end = androidx.compose.ui.geometry.Offset(size.width.toFloat(), size.height * f),
                            strokeWidth = 1f,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (nx * size.width).roundToInt() - knobPx / 2,
                                (ny * size.height).roundToInt() - knobPx / 2,
                            )
                        }
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .border(2.dp, colors.onAccent, CircleShape),
                )
            }
        }
    }
}

private fun formatFloat(v: Float, step: Float): String = when {
    step >= 1f -> String.format(Locale.US, "%.0f", v)
    step >= 0.1f -> String.format(Locale.US, "%.1f", v)
    else -> String.format(Locale.US, "%.2f", v)
}

/**
 * 紧凑声明式参数列表 (插件工具胶囊与快捷悬浮小窗共用, 对齐内置 ToolFloatPanel / QuickColorWindow 密度)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactPluginParamList(
    schema: PluginParamSchema,
    values: Map<String, PluginParamValue>,
    paramLabels: Map<String, String>?,
    optionLabels: Map<String, Map<String, String>>?,
    onPickColor: (String) -> Unit,
    onValueChange: (String, PluginParamValue) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        schema.params.forEach { def ->
            val label = paramLabels?.get(def.key) ?: def.label
            val value = values[def.key] ?: def.defaultValue()
            when (def) {
                is PluginParamDef.FloatSlider -> {
                    val v = (value as? PluginParamValue.FloatVal)?.value ?: def.default
                    val safeMax = if (def.max > def.min) def.max else def.min + 1f
                    ToolFloatSlider(
                        label = label,
                        valueText = formatFloat(v, def.step),
                        range = def.min..safeMax,
                        value = v.coerceIn(def.min, safeMax),
                        onValue = { onValueChange(def.key, PluginParamValue.FloatVal(it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is PluginParamDef.IntSlider -> {
                    val v = (value as? PluginParamValue.IntVal)?.value ?: def.default
                    val safeMax = if (def.max > def.min) def.max.toFloat() else def.min.toFloat() + 1f
                    ToolFloatSlider(
                        label = label,
                        valueText = v.toString(),
                        range = def.min.toFloat()..safeMax,
                        value = v.toFloat().coerceIn(def.min.toFloat(), safeMax),
                        onValue = { onValueChange(def.key, PluginParamValue.IntVal(it.roundToInt())) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is PluginParamDef.Toggle -> {
                    val checked = (value as? PluginParamValue.BoolVal)?.value ?: def.default
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = label,
                            color = colors.subText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            // 点击区只覆盖标签: ReSwitch 自己处理手势且不消费 down 事件,
                            // 整行 clickable 会让同一次点击既触发开关又触发行 (双写)
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onValueChange(def.key, PluginParamValue.BoolVal(!checked)) },
                        )
                        Spacer(Modifier.width(8.dp))
                        ReSwitch(
                            checked = checked,
                            onChecked = { onValueChange(def.key, PluginParamValue.BoolVal(it)) },
                            modifier = Modifier.scale(0.8f),
                        )
                    }
                }

                is PluginParamDef.Color -> {
                    val argb = (value as? PluginParamValue.ColorVal)?.argb ?: def.defaultArgb
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Theme.corners.sm))
                            .clickable { onPickColor(def.key) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = label,
                            color = colors.subText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "#%06X".format(argb and 0xFFFFFF),
                                color = colors.subText,
                                fontSize = 11.sp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(RoundedCornerShape(Theme.corners.sm))
                                    .background(Color(argb))
                                    .border(0.75.dp, colors.hairline, RoundedCornerShape(Theme.corners.sm)),
                            )
                        }
                    }
                }

                is PluginParamDef.Select -> {
                    val selected = (value as? PluginParamValue.SelectVal)?.value ?: def.default
                    val perOpt = optionLabels?.get(def.key)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = label,
                            color = colors.subText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            def.options.forEach { opt ->
                                val optText = perOpt?.get(opt.value) ?: opt.label
                                val isSel = opt.value == selected
                                Text(
                                    text = optText,
                                    color = if (isSel) colors.onAccent else colors.subText,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(Theme.corners.sm))
                                        .background(if (isSel) colors.accent else colors.panelHi)
                                        .clickable { onValueChange(def.key, PluginParamValue.SelectVal(opt.value)) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                is PluginParamDef.Point2D -> {
                    val point = value as? PluginParamValue.PointVal
                    CompactPluginPointPad(
                        label = label,
                        x = point?.x ?: def.defaultX,
                        y = point?.y ?: def.defaultY,
                        minX = def.minX,
                        maxX = def.maxX,
                        minY = def.minY,
                        maxY = def.maxY,
                    ) { nx, ny ->
                        onValueChange(def.key, PluginParamValue.PointVal(nx, ny))
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactPluginPointPad(
    label: String,
    x: Float,
    y: Float,
    minX: Float,
    maxX: Float,
    minY: Float,
    maxY: Float,
    onChange: (Float, Float) -> Unit,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val nx = if (maxX > minX) ((x - minX) / (maxX - minX)).coerceIn(0f, 1f) else 0.5f
    val ny = if (maxY > minY) ((y - minY) / (maxY - minY)).coerceIn(0f, 1f) else 0.5f
    val knobPx = with(density) { 14.dp.roundToPx() }

    fun emit(px: Float, py: Float) {
        if (size.width <= 0 || size.height <= 0) return
        val fx = (px / size.width).coerceIn(0f, 1f)
        val fy = (py / size.height).coerceIn(0f, 1f)
        onChange(minX + fx * (maxX - minX), minY + fy * (maxY - minY))
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, color = colors.subText, fontSize = 12.sp)
            Text(
                text = String.format(Locale.US, "%.2f, %.2f", x, y),
                color = colors.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(Theme.corners.sm))
                .background(colors.panelHi)
                .onSizeChanged { size = it }
                .pointerInput(minX, maxX, minY, maxY) {
                    detectTapGestures { off -> emit(off.x, off.y) }
                }
                .pointerInput(minX, maxX, minY, maxY) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        emit(change.position.x, change.position.y)
                    }
                },
        ) {
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val grid = colors.gridLine
                for (f in listOf(0.25f, 0.5f, 0.75f)) {
                    drawLine(
                        color = grid,
                        start = androidx.compose.ui.geometry.Offset(size.width * f, 0f),
                        end = androidx.compose.ui.geometry.Offset(size.width * f, size.height.toFloat()),
                        strokeWidth = 1f,
                    )
                    drawLine(
                        color = grid,
                        start = androidx.compose.ui.geometry.Offset(0f, size.height * f),
                        end = androidx.compose.ui.geometry.Offset(size.width.toFloat(), size.height * f),
                        strokeWidth = 1f,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (nx * size.width).roundToInt() - knobPx / 2,
                            (ny * size.height).roundToInt() - knobPx / 2,
                        )
                    }
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
                    .border(1.5.dp, colors.onAccent, CircleShape),
            )
        }
    }
}