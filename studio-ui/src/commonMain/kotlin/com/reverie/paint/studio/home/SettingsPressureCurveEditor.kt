/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.reverie.paint.model.PressureCurveMath
import com.reverie.paint.studio.DismissBeforeLeaving
import com.reverie.paint.studio.TabletStroke
import com.reverie.paint.studio.rememberTabletPressureSource
import com.reverie.paint.studio.resources.*
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSettingGroup
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.revoDialogSurface

/**
 * 紧凑型压力曲线预览卡片 (用于设置主页，不拦截任何外层垂直滚动)
 */
@Composable
internal fun CompactPressureCurveCard(
    points: List<Offset>,
    presetIndex: Int,
    onSelectPreset: (Int) -> Unit,
    onOpenEditDialog: () -> Unit,
    onOpenHelpDialog: () -> Unit,
    gridColor: Color,
) {
    val colors = RevoTheme.colors
    val presetNames = listOf(
        stringResource(Res.string.stylus_curve_preset_linear),
        stringResource(Res.string.stylus_curve_preset_soft),
        stringResource(Res.string.stylus_curve_preset_hard),
        stringResource(Res.string.stylus_curve_preset_scurve),
        stringResource(Res.string.stylus_curve_preset_custom),
    )
    val currentPresetName = presetNames.getOrElse(presetIndex) { presetNames.last() }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 曲线紧凑预览区 (点击直接唤起全功能弹窗)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(RevoTheme.corners.md))
                .background(colors.panelHi)
                .clickable(onClick = onOpenEditDialog)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 只读微缩曲线渲染区 (纯 Canvas 绘制，0 触摸拦截)
            val miniPreviewShape = RoundedCornerShape(RevoTheme.corners.sm)
            Box(
                modifier = Modifier
                    .size(width = 110.dp, height = 90.dp)
                    .clip(miniPreviewShape)
                    .background(colors.panel)
                    .border(1.dp, colors.hairline, miniPreviewShape),
            ) {
                val previewGrid = gridColor.copy(alpha = 0.5f)
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                    val w = size.width
                    val h = size.height

                    // 2x2 辅助网格
                    drawLine(previewGrid, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), 1.dp.toPx())
                    drawLine(previewGrid, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1.dp.toPx())

                    // 绘制样条曲线
                    val sorted = points.sortedBy { it.x }
                    if (sorted.isNotEmpty()) {
                        val path = Path()
                        val step = 60
                        for (s in 0..step) {
                            val xVal = s / step.toFloat()
                            val yVal = evaluateSpline(sorted, xVal)
                            val sx = xVal * w
                            val sy = (1f - yVal) * h
                            if (s == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                        }
                        drawPath(path, colors.accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                        sorted.forEach { pt ->
                            drawCircle(colors.accent, 2.5.dp.toPx(), Offset(pt.x * w, (1f - pt.y) * h))
                        }
                    }
                }
            }

            // 说明文案与进入弹窗按钮
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = currentPresetName,
                        color = colors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                            .background(colors.accent.copy(alpha = 0.15f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (presetIndex == PressureCurveMath.CUSTOM) Res.string.stylus_curve_tag_custom
                                else Res.string.stylus_curve_tag_preset,
                            ),
                            color = colors.accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.stylus_curve_editor_hint),
                    color = colors.subText,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.xs))
                            .background(colors.accent.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_brush),
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = stringResource(Res.string.stylus_curve_edit_btn),
                                color = colors.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 底部快捷预设栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(RevoTheme.corners.sm))
                    .background(colors.panelHi)
                    .clickable { onSelectPreset(0) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.stylus_curve_reset_linear),
                    color = colors.subText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CurvePresetIcon(0, presetIndex == 0) { onSelectPreset(0) }
                CurvePresetIcon(1, presetIndex == 1) { onSelectPreset(1) }
                CurvePresetIcon(2, presetIndex == 2) { onSelectPreset(2) }
                CurvePresetIcon(3, presetIndex == 3) { onSelectPreset(3) }
                CurvePresetIcon(4, presetIndex == 4) { onSelectPreset(4) }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenHelpDialog),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_help_circle),
                        contentDescription = stringResource(Res.string.common_help),
                        tint = colors.subText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * 压力曲线详细编辑与试笔弹窗 (彻底杜绝主页面手势冲突)
 */
@Composable
internal fun PressureCurveDetailDialog(
    points: List<Offset>,
    presetIndex: Int,
    onPointsChanged: (List<Offset>) -> Unit,
    onSelectPreset: (Int) -> Unit,
    onDismiss: () -> Unit,
    gridColor: Color,
    test: PressureTestSettings?,
) {
    val colors = RevoTheme.colors
    var showHelpDialog by remember { mutableStateOf(false) }
    DismissBeforeLeaving(onDismiss)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                // 顶部标题与关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(Res.string.stylus_curve_fine_tune),
                            color = colors.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { showHelpDialog = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_help_circle),
                                contentDescription = stringResource(Res.string.common_help),
                                tint = colors.subText,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.panelHi)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_x),
                            contentDescription = stringResource(Res.string.common_close),
                            tint = colors.subText,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 快捷预设切换
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi)
                            .clickable { onSelectPreset(0) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(Res.string.stylus_curve_reset_linear),
                            color = colors.subText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CurvePresetIcon(0, presetIndex == 0) { onSelectPreset(0) }
                        CurvePresetIcon(1, presetIndex == 1) { onSelectPreset(1) }
                        CurvePresetIcon(2, presetIndex == 2) { onSelectPreset(2) }
                        CurvePresetIcon(3, presetIndex == 3) { onSelectPreset(3) }
                        CurvePresetIcon(4, presetIndex == 4) { onSelectPreset(4) }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 核心双区：左侧曲线网格 + 右侧实时试笔画板 (平板并排，手机堆叠)
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isLandscape = maxWidth >= 500.dp
                    if (isLandscape) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(modifier = Modifier.weight(1f).aspectRatio(1.15f)) {
                                PressureCurveEditor(points, onPointsChanged, gridColor)
                            }
                            Box(modifier = Modifier.weight(1f).aspectRatio(1.15f)) {
                                StylusTestStrokeCanvas(points, test, Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(220.dp)) {
                                PressureCurveEditor(points, onPointsChanged, gridColor)
                            }
                            Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                                StylusTestStrokeCanvas(points, test, Modifier.fillMaxSize())
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(Res.string.stylus_curve_drag_hint),
                    color = colors.subText.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )

                Spacer(Modifier.height(14.dp))

                if (test != null) {
                    RevoSettingGroup {
                        item(key = Res.string.setting_speed_simulated_pressure_title) {
                            RevoSettingSwitch(
                                title = stringResource(Res.string.setting_speed_simulated_pressure_title),
                                icon = { Icon(Icons.Rounded.Speed, null) },
                                summary = stringResource(
                                    if (test.enabled) Res.string.pressure_test_simulation_on
                                    else Res.string.pressure_test_simulation_off,
                                ),
                                checked = test.enabled, onCheckedChange = test.onEnabled,
                            )
                        }
                    }
                }

                // 底部操作栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    RevoTextButton(onClick = onDismiss) {
                        Text(stringResource(Res.string.common_done), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showHelpDialog) {
        PressureCurveHelpDialog(onDismiss = { showHelpDialog = false })
    }
}

@Composable
private fun StylusTestStrokeCanvas(
    curvePoints: List<Offset>,
    test: PressureTestSettings?,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val desktop = test != null
    val source = if (desktop) rememberTabletPressureSource() else null
    val ink = remember(desktop) { PressureTestInk(desktop) }
    if (test != null) ink.project(curvePoints, test, LocalDensity.current.density)

    val padShape = RoundedCornerShape(RevoTheme.corners.md)
    Box(
        modifier = modifier
            .clip(padShape)
            .background(colors.panelHi)
            .border(1.dp, colors.hairline, padShape),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(ink, source, test?.source) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val stroke = if (desktop) TabletStroke(source) else null
                        var event = currentEvent
                        var change = down
                        while (change.pressed) {
                            change.consume()
                            val start = change === down
                            if (!desktop || start || change.position != change.previousPosition) {
                                val raw = change.pressure
                                // Keep raw samples so the preview can replay speed and curve changes once.
                                val pressure = stroke?.pressure(change, event)
                                    ?: if (raw.isFinite() && raw > 0f) raw.coerceAtMost(1f) else .5f
                                ink.add(
                                    change.position, pressure, start, change.uptimeMillis,
                                    stroke?.isStylus(change) == true, test?.source,
                                )
                            }
                            event = awaitPointerEvent()
                            change = event.changes.firstOrNull { it.id == down.id } ?: break
                        }
                    }
                },
        ) {
            val count = ink.size
            for (index in 0 until count) {
                if (ink.startsStroke(index)) {
                    if (index == count - 1 || ink.startsStroke(index + 1)) {
                        val mapped = if (test != null) ink.output(index)
                        else evaluateSpline(curvePoints, ink.input(index))
                        drawCircle(colors.text, 2.dp.toPx() + mapped * 10.dp.toPx(), ink.position(index))
                    }
                } else {
                    val mapped = if (test != null) (ink.output(index - 1) + ink.output(index)) * .5f
                    else evaluateSpline(curvePoints, (ink.input(index - 1) + ink.input(index)) * .5f)
                    drawLine(
                        color = colors.text,
                        start = ink.position(index - 1), end = ink.position(index),
                        strokeWidth = 1.5.dp.toPx() + mapped * 16.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        if (ink.size == 0) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.stylus_curve_scratchpad_title),
                    color = colors.subText.copy(alpha = 0.45f),
                    fontSize = 12.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    lineHeight = 18.sp,
                )
            }
        }

        // 左上角压感实时数值读数胶囊
        if (ink.size > 0) {
            val last = ink.size - 1
            val currentRawPressure = ink.input(last)
            val currentMappedPressure = if (desktop) ink.output(last)
            else evaluateSpline(curvePoints, currentRawPressure)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(RevoTheme.corners.xs))
                    .background(colors.panel.copy(alpha = 0.85f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(
                        if (desktop && ink.simulated(last)) Res.string.pressure_test_simulated_output
                        else Res.string.stylus_curve_input_output,
                        (currentRawPressure * 100).toInt(),
                        (currentMappedPressure * 100).toInt(),
                    ).replace("%%", "%"),
                    color = colors.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 清空按钮
        if (ink.size > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.panel.copy(alpha = 0.85f))
                    .clickable { ink.clear() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_trash),
                    contentDescription = stringResource(Res.string.stylus_curve_clear_ink),
                    tint = colors.subText,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/**
 * 曲线网格编辑器核心 (交互手势完全封箱在容器内)
 */
@Composable
private fun PressureCurveEditor(
    points: List<Offset>,
    onPointsChanged: (List<Offset>) -> Unit,
    gridColor: Color,
) {
    val colors = RevoTheme.colors
    val currentPoints by rememberUpdatedState(points)
    val currentOnPointsChanged by rememberUpdatedState(onPointsChanged)
    var draggingPointIdx by remember { mutableIntStateOf(-1) }
    var lastTapTime by remember { mutableLongStateOf(0L) }
    var lastTapIndex by remember { mutableIntStateOf(-1) }

    val editorShape = RoundedCornerShape(RevoTheme.corners.md)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(editorShape)
            .background(colors.panelHi)
            .border(1.dp, colors.hairline, editorShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    if (w <= 0f || h <= 0f) return@awaitEachGesture
                    val density = this.density
                    val touchRadiusPx = 36f * density

                    val touchOffset = down.position
                    val pts = currentPoints

                    // 检查是否命中控制点
                    var foundIdx = -1
                    for (i in pts.indices) {
                        val pt = pts[i]
                        val screenX = pt.x * w
                        val screenY = (1f - pt.y) * h
                        val dx = touchOffset.x - screenX
                        val dy = touchOffset.y - screenY
                        if (dx * dx + dy * dy <= touchRadiusPx * touchRadiusPx) {
                            foundIdx = i
                            break
                        }
                    }

                    // 双击内部控制点直接删除
                    val now = down.uptimeMillis
                    if (foundIdx > 0 && foundIdx < pts.size - 1) {
                        if (foundIdx == lastTapIndex && now - lastTapTime < 350L) {
                            val curList = pts.toMutableList()
                            curList.removeAt(foundIdx)
                            currentOnPointsChanged(curList)
                            lastTapTime = 0L
                            lastTapIndex = -1
                            draggingPointIdx = -1
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                ch.consume()
                            }
                            return@awaitEachGesture
                        }
                        lastTapTime = now
                        lastTapIndex = foundIdx
                    } else {
                        lastTapTime = 0L
                        lastTapIndex = -1
                    }

                    var activeIdx = foundIdx
                    if (activeIdx == -1) {
                        // 空白处添加新点 (上限 6 个)
                        if (pts.size < 6) {
                            val newPt = Offset(
                                (touchOffset.x / w).coerceIn(0.02f, 0.98f),
                                (1f - touchOffset.y / h).coerceIn(0f, 1f),
                            )
                            val updated = (pts + newPt).sortedBy { it.x }
                            activeIdx = updated.indexOf(newPt)
                            draggingPointIdx = activeIdx
                            currentOnPointsChanged(updated)
                        } else {
                            draggingPointIdx = -1
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                ch.consume()
                            }
                            return@awaitEachGesture
                        }
                    } else {
                        draggingPointIdx = activeIdx
                    }

                    var isDraggedOutOfCanvas = false

                    // 拖拽跟踪
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()

                        val curList = currentPoints.toMutableList()
                        if (activeIdx in curList.indices) {
                            val isInterior = activeIdx > 0 && activeIdx < curList.size - 1
                            if (isInterior) {
                                val outThresh = 30f * density
                                val p = change.position
                                isDraggedOutOfCanvas = p.y < -outThresh || p.y > h + outThresh ||
                                        p.x < -outThresh || p.x > w + outThresh
                            }

                            val curX = when (activeIdx) {
                                0 -> 0f
                                curList.lastIndex -> 1f
                                else -> {
                                    val min = curList[activeIdx - 1].x + .02f
                                    val max = curList[activeIdx + 1].x - .02f
                                    if (min <= max) (change.position.x / w).coerceIn(min, max)
                                    else curList[activeIdx].x
                                }
                            }
                            val curY = (1f - change.position.y / h).coerceIn(0f, 1f)
                            curList[activeIdx] = Offset(curX, curY)
                            currentOnPointsChanged(curList)
                        }
                    }

                    // 拖出边界释放后删除内部点
                    if (isDraggedOutOfCanvas && activeIdx > 0 && activeIdx < currentPoints.size - 1) {
                        val curList = currentPoints.toMutableList()
                        if (activeIdx in curList.indices) {
                            curList.removeAt(activeIdx)
                            currentOnPointsChanged(curList)
                        }
                    }

                    draggingPointIdx = -1
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // 4x4 细网格
            for (i in 1..3) {
                val gx = w * (i / 4f)
                val gy = h * (i / 4f)
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1.dp.toPx())
                drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1.dp.toPx())
            }

            // 绘制样条
            val sorted = points.sortedBy { it.x }
            if (sorted.isNotEmpty()) {
                val path = Path()
                val step = 120
                for (s in 0..step) {
                    val xVal = s / step.toFloat()
                    val yVal = evaluateSpline(sorted, xVal)
                    val screenX = xVal * w
                    val screenY = (1f - yVal) * h
                    if (s == 0) path.moveTo(screenX, screenY) else path.lineTo(screenX, screenY)
                }

                drawPath(
                    path = path,
                    color = colors.text,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )

                // 控制点光晕与圆点
                sorted.forEachIndexed { idx, pt ->
                    val cx = pt.x * w
                    val cy = (1f - pt.y) * h
                    val isDragging = idx == draggingPointIdx
                    if (isDragging) {
                        drawCircle(
                            color = colors.accent.copy(alpha = 0.35f),
                            radius = 12.dp.toPx(),
                            center = Offset(cx, cy),
                        )
                    }
                    drawCircle(
                        color = colors.accent,
                        radius = if (idx == 0 || idx == sorted.size - 1) 5.dp.toPx() else 4.dp.toPx(),
                        center = Offset(cx, cy),
                    )
                    drawCircle(
                        color = colors.onAccent,
                        radius = 2.5.dp.toPx(),
                        center = Offset(cx, cy),
                    )
                }
            }
        }
    }
}

private fun evaluateSpline(pts: List<Offset>, x: Float): Float =
    PressureCurveMath.map(pts, x, { it.x }, { it.y })

@Composable
private fun CurvePresetIcon(
    type: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val label = stringResource(
        when (type) {
            0 -> Res.string.stylus_curve_preset_linear
            1 -> Res.string.stylus_curve_preset_soft
            2 -> Res.string.stylus_curve_preset_hard
            3 -> Res.string.stylus_curve_preset_scurve
            else -> Res.string.stylus_curve_preset_custom
        },
    )
    val chipShape = RoundedCornerShape(RevoTheme.corners.sm)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(chipShape)
            .semantics { contentDescription = label }
            .background(if (selected) colors.accent.copy(alpha = 0.2f) else colors.panelHi)
            .then(
                if (selected) Modifier.border(1.5.dp, colors.accent, chipShape)
                else Modifier,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(18.dp)) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            val strokeColor = if (selected) colors.accent else colors.subText
            val path = Path()

            when (type) {
                0 -> { // Linear /
                    drawLine(strokeColor, Offset(2f, h - 2f), Offset(w - 2f, 2f), strokeWidth = 1.5.dp.toPx())
                }
                1 -> { // Soft / Convex ⌒
                    path.moveTo(2f, h - 2f)
                    path.cubicTo(w * 0.2f, h * 0.3f, w * 0.5f, 2f, w - 2f, 2f)
                    drawPath(path, strokeColor, style = stroke)
                }
                2 -> { // Hard / Concave ‿
                    path.moveTo(2f, h - 2f)
                    path.cubicTo(w * 0.5f, h - 2f, w * 0.8f, h * 0.7f, w - 2f, 2f)
                    drawPath(path, strokeColor, style = stroke)
                }
                3 -> { // S-Curve ~
                    path.moveTo(2f, h - 2f)
                    path.cubicTo(w * 0.4f, h - 2f, w * 0.6f, 2f, w - 2f, 2f)
                    drawPath(path, strokeColor, style = stroke)
                }
                4 -> { // Custom
                    path.moveTo(2f, h - 2f)
                    path.cubicTo(w * 0.3f, 2f, w * 0.7f, h - 2f, w - 2f, 2f)
                    drawPath(path, strokeColor, style = stroke)
                    drawCircle(strokeColor, 1.5.dp.toPx(), Offset(w * 0.5f, h * 0.5f))
                }
            }
        }
    }
}

@Composable
internal fun PressureCurveHelpDialog(onDismiss: () -> Unit) {
    DismissBeforeLeaving(onDismiss)
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = colors.panel,
        modifier = Modifier.width(340.dp),
    ) {
        Text(
            text = stringResource(Res.string.stylus_curve_help_title),
            color = colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(Res.string.stylus_curve_help_content),
            color = colors.subText,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            RevoTextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.stylus_curve_i_know), fontWeight = FontWeight.Bold)
            }
        }
    }
}
