// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingColorSlider(
    label: String,
    value: Float,
    max: Float,
    colors: List<Color>,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    onValueChange: (Float) -> Unit,
    showValueText: Boolean = true,
    unitSuffix: String = "",
    onDirectInput: (() -> Unit)? = null,
    trackShape: Shape = RectangleShape,
) {
    if (!max.isFinite() || max <= 0f || colors.size < 2) return

    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnInteractionStart by rememberUpdatedState(onInteractionStart)
    val currentOnInteractionEnd by rememberUpdatedState(onInteractionEnd)
    var isInteracting by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (isInteracting) 1.24f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 540f),
        label = "compactHsvThumbScale",
    )

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val baseTextStyle = LocalTextStyle.current
    val labelWidth = remember(baseTextStyle, density.fontScale, density.density) {
        val style = baseTextStyle.merge(TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
        maxOf(14.dp, with(density) { measurer.measure("M", style).size.width.toDp() })
    }
    // 数值列至少预留"最大数值文本"的实测宽度, 保证拖动时数值位数变化不会带动滑杆长度抖动
    // 用 min 而非固定宽度: 实测值本身已向上取整, 且预留不足时文字可自然变宽而不会被截断
    val valueMinWidth = remember(max, unitSuffix, baseTextStyle, density) {
        val style = baseTextStyle.merge(TextStyle(fontSize = 11.sp))
        maxOf(32.dp, with(density) { measurer.measure("${max.roundToInt()}$unitSuffix", style).size.width.toDp() })
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = RevoTheme.colors.subText,
                fontSize = 11.sp, lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.widthIn(min = labelWidth)
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(9.dp)
                .clip(trackShape)
                .background(remember(colors) { Brush.horizontalGradient(colors) })
                .pointerInput(max) {
                    awaitEachGesture {
                        val down = awaitFirstDown().also { it.consume() }
                        if (size.width <= 0) return@awaitEachGesture
                        isInteracting = true
                        currentOnInteractionStart()
                        val updateVal = { pos: Offset ->
                            if (pos.x.isFinite()) {
                                val frac = (pos.x / size.width).coerceIn(0f, 1f)
                                currentOnValueChange(frac * max)
                            }
                        }
                        updateVal(down.position)

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                updateVal(change.position)
                                change.consume()
                            }
                        } finally {
                            isInteracting = false
                            currentOnInteractionEnd()
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = ((value / max).coerceIn(0f, 1f)) * size.width
                val r = 5.dp.toPx() * thumbScale
                drawCircle(Color.White, radius = r, center = Offset(cx, size.height / 2f))
                drawCircle(
                    color = Color.Black.copy(alpha = 0.55f),
                    radius = r,
                    center = Offset(cx, size.height / 2f),
                    style = Stroke(1.2.dp.toPx())
                )
            }
        }
        if (showValueText) {
            Spacer(Modifier.width(6.dp))
            val textDisplay = "${value.roundToInt()}$unitSuffix"
            Text(
                text = textDisplay,
                color = RevoTheme.colors.text,
                fontSize = 11.sp, lineHeight = 14.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .widthIn(min = valueMinWidth)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                    .clickable(enabled = onDirectInput != null) { onDirectInput?.invoke() }
                    .padding(vertical = 1.dp)
            )
        }
    }
}

/** Keep slider metrics, color ramps and exact input identical across the wheel and numeric pages. */
@Composable
fun PaintingHsvSliders(
    hue: Float,
    saturation: Float,
    value: Float,
    onHue: (Float) -> Unit,
    onSaturation: (Float) -> Unit,
    onValue: (Float) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    resolve: (Float, Float) -> Color,
    showHue: Boolean = true,
    valueLabel: String = "V",
    numberInput: @Composable (String, Float, Float, String, (Float) -> Unit, () -> Unit) -> Unit,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    @Composable
    fun channel(name: String, amount: Float, max: Float, ramp: List<Color>, suffix: String, update: (Float) -> Unit) {
        PaintingColorSlider(
            name, amount, max, ramp, onStart, onEnd, update,
            unitSuffix = suffix, onDirectInput = { editing = name },
        )
        if (editing == name) numberInput(name, amount, max, suffix, update) { editing = null }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showHue) channel("H", hue, 360f, hueSpectrum, "°", onHue)
        channel("S", saturation * 100, 100f, listOf(resolve(0f, value), resolve(1f, value)), "%") {
            onSaturation(it / 100f)
        }
        channel(valueLabel, value * 100, 100f, listOf(resolve(saturation, 0f), resolve(saturation, 1f)), "%") {
            onValue(it / 100f)
        }
    }
}
