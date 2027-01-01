/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.DrawableResource
import top.reverienook.revo.ui.RevoIconButton
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.CurvePreset
import com.reverie.paint.model.DynamicOptionConfig
import androidx.compose.foundation.interaction.MutableInteractionSource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/**
 * 笔刷参数动力学曲线组件
 *
 * 规范采用「紧凑微缩胶囊预览 + 全功能大尺寸弹窗调校」架构：
 * 1. 卡片内仅展示紧凑微缩预览与传感器徽标，消除纵向过度堆叠
 * 2. 点击唤起专属大尺寸调校弹窗，采用单手势 awaitEachGesture 内核，彻底解决坐标系错位与拖拽手势冲突
 * 3. 弹窗内集成硬件压感试笔条与预设切换，支持所见即所得调校
 */
@Composable
fun PaintingDynamicCurveEditor(
    config: DynamicOptionConfig,
    onConfigChange: (DynamicOptionConfig) -> Unit,
    modifier: Modifier = Modifier,
    liveInput: Float = -1f,
    cardBg: Color = RevoTheme.colors.panel,
    borderCol: Color = RevoTheme.colors.border,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    title: String? = null,
    sensors: List<BrushSensor> = BrushSensor.entries,
    showStrength: Boolean = true,
    readout: @Composable (Float, (Float) -> Unit) -> Unit = { value, _ ->
        Text("${(value * 100).toInt()}%", fontSize = 11.sp)
    },
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    var showDialog by remember { mutableStateOf(false) }
    val resolvedTitle = title ?: stringResource(Res.string.brush_dynamics_expand_title)

    val currentSensor = remember(config.sensorId) {
        BrushSensor.fromId(config.sensorId)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 顶栏：左侧标题与传感器药丸，右侧重置按钮与开关 (完全对齐 Studio 统一交互与尺度)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .curveClickable {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onConfigChange(config.copy(enabled = !config.enabled))
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = resolvedTitle,
                    color = textMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                )
                if (config.enabled) {
                    val pillInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .pressScale(pillInteraction, pressedScale = 0.94f)
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .background(colors.accent.copy(alpha = 0.16f))
                            .clickable(interactionSource = pillInteraction, indication = null) { showDialog = true }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                painter = painterResource(currentSensor.iconRes),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = stringResource(currentSensor.titleRes),
                                color = colors.accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (config.enabled) {
                    CurveIconButton(
                        icon = Res.drawable.ic_refresh,
                        description = stringResource(Res.string.brush_dynamics_reset),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onConfigChange(
                                config.copy(
                                    points = CurvePreset.LINEAR.createPoints(),
                                    strength = 1.0f,
                                )
                            )
                        },
                        size = 28.dp,
                        iconSize = 13.dp,
                        tint = textSub,
                    )
                }
                RevoSwitch(
                    checked = config.enabled,
                    onCheckedChange = { checked ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfigChange(config.copy(enabled = checked))
                    },
                )
            }
        }

        // 启用状态下：微缩曲线条目
        if (config.enabled) {
            val previewInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(previewInteraction, pressedScale = 0.985f)
                    .clip(RoundedCornerShape(RevoTheme.corners.md))
                    .background(colors.panelHi)
                    .clickable(interactionSource = previewInteraction, indication = null) { showDialog = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 微缩高清曲线预览
                Box(
                    modifier = Modifier
                        .size(width = 72.dp, height = 44.dp)
                        .clip(RoundedCornerShape(RevoTheme.corners.sm))
                        .background(colors.bg),
                ) {
                    Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
                        val w = size.width
                        val h = size.height

                        val gridCol = colors.text.copy(alpha = 0.10f)
                        drawLine(gridCol, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), 0.8f)
                        drawLine(gridCol, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 0.8f)

                        val path = Path()
                        val step = 40
                        for (s in 0..step) {
                            val xVal = s / step.toFloat()
                            val yVal = config.evaluate(xVal)
                            val sx = xVal * w
                            val sy = (1f - yVal) * h
                            if (s == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                        }
                        drawPath(path, colors.accent, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))

                        config.points.forEach { pt ->
                            drawCircle(colors.accent, 2.dp.toPx(), Offset(pt.x * w, (1f - pt.y) * h))
                        }

                        if (liveInput in 0f..1f) {
                            val liveX = liveInput * w
                            val liveY = (1f - config.evaluate(liveInput)) * h
                            drawCircle(colors.text, 3.dp.toPx(), Offset(liveX, liveY))
                        }
                    }
                }

                // 中间信息
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(currentSensor.titleRes),
                        color = textMain,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = (if (showStrength) "${(config.strength * 100).toInt()}% · " else "") +
                            stringResource(Res.string.brush_studio_curve_edit),
                        color = textSub,
                        fontSize = 10.sp,
                    )
                }

                Icon(
                    painter = painterResource(Res.drawable.ic_chevron),
                    contentDescription = null,
                    tint = textSub.copy(alpha = 0.7f),
                    modifier = Modifier.size(12.dp).rotate(-90f),
                )
            }
        }
    }

    if (showDialog) {
        BrushDynamicCurveDialog(
            config = config,
            onConfigChange = onConfigChange,
            onDismiss = { showDialog = false },
            cardBg = cardBg,
            textMain = textMain,
            textSub = textSub,
            borderCol = borderCol,
            title = resolvedTitle,
            sensors = sensors,
            showStrength = showStrength,
            readout = readout,
        )
    }
}

/**
 * 动力学曲线大尺寸精调弹窗
 */
@Composable
internal fun BrushDynamicCurveDialog(
    config: DynamicOptionConfig,
    onConfigChange: (DynamicOptionConfig) -> Unit,
    onDismiss: () -> Unit,
    cardBg: Color,
    textMain: Color,
    textSub: Color,
    borderCol: Color,
    title: String,
    sensors: List<BrushSensor>,
    readout: @Composable (Float, (Float) -> Unit) -> Unit,
    showStrength: Boolean = true,
) {
    val colors = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    var showSensorDropdown by remember { mutableStateOf(false) }

    val currentSensor = remember(config.sensorId) {
        BrushSensor.fromId(config.sensorId)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .curveClickable(onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(min = 320.dp, max = 580.dp)
                    .fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(RevoTheme.corners.panel))
                    .background(colors.panel)
                    .clickable(enabled = false) {}
                    .padding(18.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 1. 顶栏：标题 + 传感器切换胶囊 + 关闭按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = title.ifBlank { stringResource(Res.string.brush_dynamics_expand_title) },
                                color = textMain,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(Res.string.brush_dynamics_add_point_hint),
                                color = textSub,
                                fontSize = 11.sp,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // 传感器下拉选择
                            if (sensors.size > 1) Box {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(RevoTheme.corners.sm))
                                        .background(colors.accent.copy(alpha = 0.15f))
                                        .curveClickable { showSensorDropdown = true }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(currentSensor.iconRes),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = stringResource(currentSensor.titleRes),
                                            color = colors.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_chevron),
                                            contentDescription = null,
                                            tint = colors.accent.copy(alpha = 0.7f),
                                            modifier = Modifier.size(11.dp),
                                        )
                                    }
                                }

                                RevoDropdownMenu(
                                    expanded = showSensorDropdown,
                                    onDismissRequest = { showSensorDropdown = false },
                                ) {
                                    sensors.forEach { sensor ->
                                        RevoDropdownMenuItem(
                                            text = stringResource(sensor.titleRes),
                                            leadingIcon = {
                                                Icon(painterResource(sensor.iconRes), null, Modifier.size(18.dp))
                                            },
                                            selected = sensor == currentSensor,
                                            onClick = {
                                                showSensorDropdown = false
                                                onConfigChange(config.copy(sensorId = sensor.id))
                                            },
                                        )
                                    }
                                }
                            }

                            // 关闭按钮
                            CurveIconButton(
                                Res.drawable.ic_x,
                                stringResource(Res.string.common_close),
                                onDismiss,
                                size = 30.dp,
                                tint = textSub,
                            )
                        }
                    }

                    // 2. 快捷预设切换栏 (水平可滑动)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CurvePreset.entries.forEach { preset ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                                    .background(colors.panelHi.copy(alpha = 0.8f))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onConfigChange(config.copy(points = preset.createPoints()))
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = stringResource(preset.titleRes),
                                    color = textMain,
                                    fontSize = 11.sp,
                                )
                            }
                        }

                        // 水平反转
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(RevoTheme.corners.sm))
                                .background(colors.panelHi.copy(alpha = 0.8f))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val inverted = config.points.map { CurvePoint.of(1f - it.x, it.y) }
                                        .sortedBy { it.x }
                                    onConfigChange(config.copy(points = inverted))
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(stringResource(Res.string.brush_dynamics_invert_h), color = textSub, fontSize = 11.sp)
                        }

                        // 垂直反转
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(RevoTheme.corners.sm))
                                .background(colors.panelHi.copy(alpha = 0.8f))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val inverted = config.points.map { CurvePoint.of(it.x, 1f - it.y) }
                                    onConfigChange(config.copy(points = inverted))
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(stringResource(Res.string.brush_dynamics_invert_v), color = textSub, fontSize = 11.sp)
                        }
                    }

                    // 3. 核心大尺寸曲线交互网格 (单手势引擎内核)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(RevoTheme.corners.md))
                            .background(colors.panelHi),
                    ) {
                        DynamicCurveEditorCanvas(
                            config = config,
                            onPointsChanged = { newPts ->
                                onConfigChange(config.copy(points = newPts))
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    // 4. 实时硬件压感试笔条
                    DynamicTestStrokeCanvas(
                        config = config,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp),
                    )

                    // 5. 影响强度调节滑块
                    if (showStrength) Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.brush_dynamics_strength),
                            color = textSub,
                            fontSize = 11.sp,
                            modifier = Modifier.width(76.dp),
                        )
                        RevoSlider(
                            value = config.strength,
                            onValueChange = { onConfigChange(config.copy(strength = it.coerceIn(0.05f, 1f))) },
                            modifier = Modifier.weight(1f).height(20.dp),
                        )
                        readout(config.strength) { onConfigChange(config.copy(strength = it)) }
                    }

                    // 底部操作栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        RevoTextButton(onClick = onDismiss) {
                            Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 实时硬件压感试笔条：用笔轻重划线，实时体验当前曲线映射过渡
 */
private data class TestStrokePoint(val x: Float, val y: Float, val pressure: Float)

@Composable
private fun DynamicTestStrokeCanvas(
    config: DynamicOptionConfig,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val tabletSource by rememberUpdatedState(rememberTabletPressureSource())
    var strokes by remember { mutableStateOf(listOf<List<TestStrokePoint>>()) }
    var activeStroke by remember { mutableStateOf<List<TestStrokePoint>?>(null) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(config) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val tablet = tabletSource?.let { TabletStroke(it) }
                        val initP = tablet?.pressure(down, currentEvent)
                            ?: if (down.pressure > 0f) down.pressure else 0.5f
                        val active = mutableListOf(TestStrokePoint(down.position.x, down.position.y, initP))
                        activeStroke = active.toList()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()

                            val p = tablet?.pressure(change, event)
                                ?: if (change.pressure > 0f) change.pressure else 0.5f
                            active.add(TestStrokePoint(change.position.x, change.position.y, p))
                            activeStroke = active.toList()
                        }

                        strokes = strokes + listOf(active.toList())
                        activeStroke = null
                    }
                },
        ) {
            val all = strokes + (activeStroke?.let { listOf(it) } ?: emptyList())
            for (stroke in all) {
                if (stroke.size == 1) {
                    val p = stroke[0]
                    val mappedP = config.evaluate(p.pressure)
                    val r = 2.dp.toPx() + mappedP * 8.dp.toPx()
                    drawCircle(colors.text, radius = r, center = Offset(p.x, p.y))
                } else {
                    for (i in 0 until stroke.size - 1) {
                        val p0 = stroke[i]
                        val p1 = stroke[i + 1]
                        val mappedP = config.evaluate((p0.pressure + p1.pressure) * 0.5f)
                        val strokeW = 1.5.dp.toPx() + mappedP * 14.dp.toPx()
                        drawLine(
                            color = colors.text,
                            start = Offset(p0.x, p0.y),
                            end = Offset(p1.x, p1.y),
                            strokeWidth = strokeW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        // 提示文案与清空按钮
        if (strokes.isEmpty() && activeStroke == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(Res.string.brush_studio_curve_test_hint),
                    color = colors.subText.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.panel.copy(alpha = 0.8f))
                    .clickable { strokes = emptyList() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_trash),
                    contentDescription = null,
                    tint = colors.subText,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

private fun Modifier.curveClickable(onClick: () -> Unit) =
    clickable(interactionSource = null, indication = null, onClick = onClick)

@Composable
private fun CurveIconButton(
    icon: DrawableResource, description: String, onClick: () -> Unit, size: Dp, tint: Color, iconSize: Dp = 18.dp,
) {
    RevoIconButton(description = description, onClick = onClick, size = size, iconSize = iconSize) { _, side ->
        Icon(painterResource(icon), null, Modifier.size(side), tint)
    }
}

private val CurvePreset.titleRes get() = when (this) {
    CurvePreset.LINEAR -> Res.string.brush_curve_preset_linear
    CurvePreset.SOFT -> Res.string.brush_curve_preset_soft
    CurvePreset.HARD -> Res.string.brush_curve_preset_hard
    CurvePreset.S_CURVE -> Res.string.brush_curve_preset_scurve
    CurvePreset.PEAK -> Res.string.brush_curve_preset_peak
    CurvePreset.STEPS -> Res.string.brush_curve_preset_steps
}

internal val BrushSensor.titleRes get() = when (this) {
    BrushSensor.PRESSURE -> Res.string.brush_sensor_pressure
    BrushSensor.SPEED -> Res.string.brush_sensor_speed
    BrushSensor.DRAWING_ANGLE -> Res.string.brush_sensor_drawingangle
    BrushSensor.TILT_ELEVATION -> Res.string.brush_sensor_tilt_elevation
    BrushSensor.TILT_DIRECTION -> Res.string.brush_sensor_tilt_direction
    BrushSensor.TILT_X -> Res.string.brush_sensor_tilt_x
    BrushSensor.TILT_Y -> Res.string.brush_sensor_tilt_y
    BrushSensor.ROTATION -> Res.string.brush_sensor_rotation
    BrushSensor.TANGENTIAL_PRESSURE -> Res.string.brush_sensor_tangential_pressure
    BrushSensor.FADE -> Res.string.brush_sensor_fade
    BrushSensor.DISTANCE -> Res.string.brush_sensor_distance
    BrushSensor.TIME -> Res.string.brush_sensor_time
    BrushSensor.FUZZY -> Res.string.brush_sensor_fuzzy
    BrushSensor.FUZZY_STROKE -> Res.string.brush_sensor_fuzzy_stroke
    BrushSensor.PERSPECTIVE -> Res.string.brush_sensor_perspective
}

private val BrushSensor.iconRes get() = when (this) {
    BrushSensor.PRESSURE -> Res.drawable.ic_hand
    BrushSensor.SPEED -> Res.drawable.ic_line
    BrushSensor.DRAWING_ANGLE -> Res.drawable.ic_rotate_cw
    BrushSensor.TILT_ELEVATION -> Res.drawable.ic_pencil
    BrushSensor.TILT_DIRECTION -> Res.drawable.ic_rotate_ccw
    BrushSensor.TILT_X -> Res.drawable.ic_flip_h
    BrushSensor.TILT_Y -> Res.drawable.ic_flip_v
    BrushSensor.ROTATION -> Res.drawable.ic_refresh
    BrushSensor.TANGENTIAL_PRESSURE -> Res.drawable.ic_sliders
    BrushSensor.FADE -> Res.drawable.ic_droplet
    BrushSensor.DISTANCE -> Res.drawable.ic_repeat_loop
    BrushSensor.TIME -> Res.drawable.ic_clock
    BrushSensor.FUZZY -> Res.drawable.ic_grid
    BrushSensor.FUZZY_STROKE -> Res.drawable.ic_grid
    BrushSensor.PERSPECTIVE -> Res.drawable.ic_grid
}
