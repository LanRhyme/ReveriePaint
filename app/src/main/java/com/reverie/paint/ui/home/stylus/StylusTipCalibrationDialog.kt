/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.calibrateStylusTipFromTap
import com.reverie.paint.core.nudgeStylusTipOffset
import com.reverie.paint.core.resetStylusTipOffset
import com.reverie.paint.core.stylusTipOffsetForDisplay
import com.reverie.paint.model.StylusTipOffset
import com.reverie.paint.ui.theme.Theme

/**
 * 笔尖落点校准弹窗 (对标 CLIP STUDIO 的"触摸位置调整")。
 *
 * 两种用法:
 * 1) 点按校准: 把笔尖对准校准板十字中心轻点一次, 由上报点与目标的差直接反解修正量;
 * 2) 手动微调: 方向键按 [step] 步进平移, 校准板上的标记点实时跟随"修正后落点"。
 *
 * 修正量以设备自然方向的 px 存储 ([StylusTipOffset]), 展示与微调都换算到当前屏幕朝向,
 * 因此横竖屏来回切换不会把补偿方向拧反。
 */
@Composable
internal fun StylusTipCalibrationDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    // 以 configuration 为 key: 横竖屏切换后重算朝向, 避免用旧朝向换算修正量
    val hostView = LocalView.current
    val configuration = LocalConfiguration.current
    val rotation = remember(hostView, configuration) { hostView.display?.rotation ?: 0 }
    // 屏幕够宽才把两块面板并排 (窄屏并排会挤到没法点按)。
    // 刻意用 screenWidthDp 而非 LocalWindowInfo.containerSize: Dialog 首帧 containerSize
    // 可能还是 0, 会导致"先堆叠再并排"的跳变; 这个弹窗宽度本就按屏幕宽度算 (0.92f 封顶 720dp)。
    @SuppressLint("ConfigurationScreenWidthHeight")
    val widePads = configuration.screenWidthDp >= 720
    val offset = vm.stylusTipOffsetForDisplay(rotation)

    var step by remember { mutableIntStateOf(1) }
    // 试画时临时禁用弹窗滚动: 笔划手势不能被滚动容器抢走 (否则线会断成两截)
    var padDrawing by remember { mutableStateOf(false) }
    val dialogScroll = rememberScrollState()
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var hasTap by remember { mutableStateOf(false) }
    var lastTapX by remember { mutableStateOf(0f) }
    var lastTapY by remember { mutableStateOf(0f) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth(0.92f)
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(dialogScroll, enabled = !padDrawing),
            ) {
                StylusDialogHeader(
                    badgeText = stringResource(R.string.stylus_tip_offset_badge),
                    title = stringResource(R.string.stylus_tip_offset_title),
                    onClose = onDismiss,
                )

                Spacer(Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.stylus_tip_offset_desc),
                    color = colors.subText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )

                // 宽屏 (平板/横屏) 时校准板与测试面板左右并排: 左手点校准、右手随手试画, 不用来回滚
                if (widePads) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            CalibrationPadSection(
                                offset = offset,
                                hasTap = hasTap,
                                lastTapX = lastTapX,
                                lastTapY = lastTapY,
                                onSizeChanged = { padSize = it },
                                onTap = { x, y ->
                                    if (padSize.width > 0 && padSize.height > 0) {
                                        hasTap = true
                                        lastTapX = x
                                        lastTapY = y
                                        vm.calibrateStylusTipFromTap(
                                            targetX = padSize.width / 2f,
                                            targetY = padSize.height / 2f,
                                            tapX = x,
                                            tapY = y,
                                            displayRotation = rotation,
                                        )
                                    }
                                },
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            TestPadSection(offset = offset, onStrokeActive = { padDrawing = it })
                        }
                    }
                } else {
                    CalibrationPadSection(
                        offset = offset,
                        hasTap = hasTap,
                        lastTapX = lastTapX,
                        lastTapY = lastTapY,
                        onSizeChanged = { padSize = it },
                        onTap = { x, y ->
                            if (padSize.width > 0 && padSize.height > 0) {
                                hasTap = true
                                lastTapX = x
                                lastTapY = y
                                vm.calibrateStylusTipFromTap(
                                    targetX = padSize.width / 2f,
                                    targetY = padSize.height / 2f,
                                    tapX = x,
                                    tapY = y,
                                    displayRotation = rotation,
                                )
                            }
                        },
                    )
                    TestPadSection(offset = offset, onStrokeActive = { padDrawing = it })
                }

                StylusDialogSectionTitle(stringResource(R.string.stylus_tip_offset_fine_section))

                StylusDialogCard {
                    // 当前修正量读数 + 复位
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.stylus_tip_offset_readout,
                                offset.x,
                                offset.y,
                            ),
                            color = if (offset.isZero) colors.subText else colors.accent,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(Theme.corners.sm))
                                .background(colors.panel)
                                .clickable(enabled = !offset.isZero) { vm.resetStylusTipOffset() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.stylus_tip_offset_reset),
                                color = if (offset.isZero) colors.subText.copy(alpha = 0.5f) else colors.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    StylusDialogDivider()

                    // 方向键 + 步进
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TipArrowPad(
                            onNudge = { dx, dy -> vm.nudgeStylusTipOffset(dx, dy, rotation) },
                            step = step,
                        )
                        Spacer(Modifier.width(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.stylus_tip_offset_step),
                                color = colors.text,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 5, 10).forEach { candidate ->
                                    val selected = candidate == step
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(Theme.corners.sm))
                                            .background(if (selected) colors.accent else colors.panel)
                                            .clickable { step = candidate }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.stylus_tip_offset_step_unit,
                                                candidate,
                                            ),
                                            color = if (selected) colors.onAccent else colors.subText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.stylus_tip_offset_fine_hint),
                                color = colors.subText,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                StylusDialogDoneButton(onClick = onDismiss)
            }
        }
    }
}

/** 校准板: 网格 + 中心十字 + "修正后落点"标记; 点按即自动校准 */
@Composable
private fun CalibrationPad(
    offset: StylusTipOffset,
    hasTap: Boolean,
    lastTapX: Float,
    lastTapY: Float,
    onSizeChanged: (IntSize) -> Unit,
    onTap: (Float, Float) -> Unit,
) {
    val colors = Theme.current
    val tapSlopPx = with(LocalDensity.current) { 20.dp.toPx() }
    // 落点记录: 只在"轻点"时取点 —— 用户顺手在校准板上划一笔不该改写已调好的校准值
    val tapAnchor = remember { FloatArray(2) { Float.NaN } }
    val padShape = Theme.cornerShape(14.dp)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
            .clip(padShape)
            .background(colors.panelHi)
            .border(1.dp, colors.hairline, padShape)
            .onSizeChanged(onSizeChanged)
            .pointerInteropFilter { event ->
                // pointerInteropFilter 收到的坐标已被平移到本 Composable 局部坐标系。
                // 只有手写笔参与自动校准: 手指接触是一块面而非一个点, 拿它反解会把修正量带偏。
                if (event.pointerCount <= 0) return@pointerInteropFilter false
                val toolType = event.getToolType(0)
                val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS ||
                    toolType == MotionEvent.TOOL_TYPE_ERASER
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        tapAnchor[0] = if (isStylus) event.getX(0) else Float.NaN
                        tapAnchor[1] = if (isStylus) event.getY(0) else Float.NaN
                    }
                    MotionEvent.ACTION_UP -> {
                        val startX = tapAnchor[0]
                        val startY = tapAnchor[1]
                        tapAnchor[0] = Float.NaN
                        tapAnchor[1] = Float.NaN
                        if (startX.isFinite() && startY.isFinite()) {
                            val dx = event.getX(0) - startX
                            val dy = event.getY(0) - startY
                            if (dx * dx + dy * dy <= tapSlopPx * tapSlopPx) {
                                onTap(event.getX(0), event.getY(0))
                            }
                        }
                    }
                    else -> Unit
                }
                true
            },
    ) {
        val grid = colors.hairline
        val accent = colors.accent
        val cx = size.width / 2f
        val cy = size.height / 2f

        // 3x3 网格, 给笔尖一个可对齐的视觉基准
        for (i in 1..2) {
            val x = size.width / 3f * i
            val y = size.height / 3f * i
            drawLine(grid, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }

        // 中心靶心
        drawLine(accent, Offset(cx - 18.dp.toPx(), cy), Offset(cx + 18.dp.toPx(), cy), 1.4.dp.toPx())
        drawLine(accent, Offset(cx, cy - 18.dp.toPx()), Offset(cx, cy + 18.dp.toPx()), 1.4.dp.toPx())
        drawCircle(accent, radius = 9.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.4.dp.toPx()))

        // 标记点 = 上报点 + 当前修正量, 即"修正后墨迹落点": 落在靶心即表示已对齐。
        // 尚未点按测量时以上报点=靶心为前提, 让方向键的平移量能直接看到。
        if (hasTap || !offset.isZero) {
            val anchorX = if (hasTap) lastTapX else cx
            val anchorY = if (hasTap) lastTapY else cy
            val mx = anchorX + offset.x
            val my = anchorY + offset.y
            if (mx in -20f..(size.width + 20f) && my in -20f..(size.height + 20f)) {
                drawLine(accent.copy(alpha = 0.3f), Offset(cx, cy), Offset(mx, my), 1.dp.toPx())
                drawCircle(accent.copy(alpha = 0.18f), radius = 8.dp.toPx(), center = Offset(mx, my))
                drawCircle(accent, radius = 8.dp.toPx(), center = Offset(mx, my), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** 十字排列的方向键 (步进由调用方传入) */
@Composable
private fun TipArrowPad(
    onNudge: (Int, Int) -> Unit,
    step: Int,
) {
    val colors = Theme.current

    @Composable
    fun arrow(
        modifier: Modifier,
        dx: Int,
        dy: Int,
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
    ) {
        Box(
            modifier = modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.panel)
                .clickable { onNudge(dx * step, dy * step) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        arrow(
            Modifier,
            0,
            -1,
            Icons.Rounded.KeyboardArrowUp,
            stringResource(R.string.stylus_tip_offset_up),
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            arrow(
                Modifier,
                -1,
                0,
                Icons.Rounded.KeyboardArrowLeft,
                stringResource(R.string.stylus_tip_offset_left),
            )
            Spacer(Modifier.width(6.dp))
            arrow(
                Modifier,
                1,
                0,
                Icons.Rounded.KeyboardArrowRight,
                stringResource(R.string.stylus_tip_offset_right),
            )
        }
        Spacer(Modifier.height(6.dp))
        arrow(
            Modifier,
            0,
            1,
            Icons.Rounded.KeyboardArrowDown,
            stringResource(R.string.stylus_tip_offset_down),
        )
    }
}

/**
 * 测试面板: 用当前修正量实时落笔, 便于当场比对"修正后落点"与真实笔尖。
 *
 * 面板本体是原生 [TipTestPadView] (与主画布同源: 直接吃 MotionEvent、墨迹光栅化、只 invalidate 自己)。
 * 不要把这里换回 Compose 的 Canvas/pointerInteropFilter —— 笔输入 120~240Hz 时逐事件走 Compose
 * 指针管线会把主线程吃满, 现象就是"画到一半卡住"。
 */
@Composable
private fun CalibrationTestPad(
    offset: StylusTipOffset,
    onStrokeActive: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    var padView by remember { mutableStateOf<TipTestPadView?>(null) }

    val accentArgb = colors.accent.toArgb()
    val padArgb = colors.panelHi.toArgb()
    val gridArgb = colors.hairline.toArgb()
    val hintArgb = colors.subText.copy(alpha = 0.55f).toArgb()
    val clearLabel = stringResource(R.string.stylus_tip_offset_test_clear)

    Box(modifier = modifier.fillMaxWidth()) {
        AndroidView(
            factory = { context ->
                TipTestPadView(context).also { view ->
                    view.onStrokeActiveChanged = onStrokeActive
                    view.accentColor = accentArgb
                    view.padColor = padArgb
                    view.gridColor = gridArgb
                    view.hintColor = hintArgb
                    padView = view
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .clip(Theme.cornerShape(14.dp)),
            update = { view ->
                view.onStrokeActiveChanged = onStrokeActive
                view.accentColor = accentArgb
                view.padColor = padArgb
                view.gridColor = gridArgb
                view.hintColor = hintArgb
                view.setTipOffset(offset.x, offset.y)
            },
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .clip(RoundedCornerShape(Theme.corners.sm))
                .background(colors.panel.copy(alpha = 0.9f))
                .clickable { padView?.resetTestPad() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Text(
                text = clearLabel,
                color = colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 校准板区块 (标题 + 板 + 说明): 并排/堆叠两种布局共用 */
@Composable
private fun CalibrationPadSection(
    offset: StylusTipOffset,
    hasTap: Boolean,
    lastTapX: Float,
    lastTapY: Float,
    onSizeChanged: (IntSize) -> Unit,
    onTap: (Float, Float) -> Unit,
) {
    val colors = Theme.current
    Column(modifier = Modifier.fillMaxWidth()) {
        StylusDialogSectionTitle(stringResource(R.string.stylus_tip_offset_pad_section))
        CalibrationPad(
            offset = offset,
            hasTap = hasTap,
            lastTapX = lastTapX,
            lastTapY = lastTapY,
            onSizeChanged = onSizeChanged,
            onTap = onTap,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.stylus_tip_offset_pad_hint),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
    }
}

/** 测试面板区块 (标题 + 面板 + 说明) */
@Composable
private fun TestPadSection(
    offset: StylusTipOffset,
    onStrokeActive: (Boolean) -> Unit,
) {
    val colors = Theme.current
    Column(modifier = Modifier.fillMaxWidth()) {
        StylusDialogSectionTitle(stringResource(R.string.stylus_tip_offset_test_section))
        CalibrationTestPad(offset = offset, onStrokeActive = onStrokeActive)
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.stylus_tip_offset_test_hint),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
    }
}
