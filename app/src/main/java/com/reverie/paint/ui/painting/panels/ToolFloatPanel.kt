/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon
import kotlin.math.roundToInt

import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.core.*
import top.reverienook.revo.ui.RevoSelectionTrack
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.glassBorder
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.revoResize

/**
 * Premium glassmorphism-style floating capsule with entry animations and drag support.
 */
@Composable
fun ToolFloatPanel(
    modifier: Modifier = Modifier,
    vm: PaintViewModel? = null,
    hazeState: HazeState? = null,
    slot: UiPanelSlot = UiPanelSlot.BOTTOM_TOOL_PANEL,
    content: @Composable () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var barW by remember { mutableFloatStateOf(0f) }
    var barH by remember { mutableFloatStateOf(0f) }
    var restX by remember { mutableFloatStateOf(0f) }
    var restY by remember { mutableFloatStateOf(0f) }
    var hasRestOrigin by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var edgeAnchor by remember { mutableStateOf<FloatingEdgeAnchor?>(null) }
    // 拖拽期每帧夹取, 复用一个结果容器, 不产生 Pair
    val clampOut = remember { WindowOrigin() }
    val capsuleShape = Theme.cornerShape(18.dp)

    FloatingEdgeAnchorRebaseEffect(
        enabled = vm != null,
        isDragging = isDragging,
        anchor = edgeAnchor,
        hostW = vm?.floatingHostWidthPx ?: 0f,
        hostH = vm?.floatingHostHeightPx ?: 0f,
        isLandscape = vm?.isLandscapeMode ?: true,
        restX = restX,
        restY = restY,
        hasRestOrigin = hasRestOrigin,
        panelW = barW,
        panelH = barH,
        keepInsidePx = 48f * density.density,
        currentOffset = dragOffset,
        out = clampOut,
        onApplyOffset = { dragOffset = it },
    )

    val maxCapsuleW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 16)
        .coerceAtLeast(240).dp
    Row(
        modifier = modifier
            .widthIn(max = maxCapsuleW)
            .offset { IntOffset(dragOffset.x.roundToInt(), dragOffset.y.roundToInt()) }
            .onSizeChanged {
                barW = it.width.toFloat()
                barH = it.height.toFloat()
            }
            .onGloballyPositioned { coords ->
                val rest = computeFloatingRestOrigin(coords.positionInRoot(), dragOffset)
                restX = rest.x
                restY = rest.y
                hasRestOrigin = true
            }
            .reportUiSlot(vm, slot)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = {
                        isDragging = false
                        val hostW = vm?.floatingHostWidthPx ?: 0f
                        val hostH = vm?.floatingHostHeightPx ?: 0f
                        if (hostW > 0f && hostH > 0f && barW > 0f && barH > 0f) {
                            edgeAnchor = captureEdgeAnchor(
                                restX + dragOffset.x,
                                restY + dragOffset.y,
                                barW,
                                barH,
                                hostW,
                                hostH,
                            )
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        val hostW = vm?.floatingHostWidthPx ?: 0f
                        val hostH = vm?.floatingHostHeightPx ?: 0f
                        if (hostW > 0f && hostH > 0f && barW > 0f && barH > 0f) {
                            edgeAnchor = captureEdgeAnchor(
                                restX + dragOffset.x,
                                restY + dragOffset.y,
                                barW,
                                barH,
                                hostW,
                                hostH,
                            )
                        }
                    },
                ) { change, dragAmount ->
                    change.consume()
                    val hostW = vm?.floatingHostWidthPx ?: 0f
                    val hostH = vm?.floatingHostHeightPx ?: 0f
                    dragOffset = clampFloatingDragOffset(
                        restX = restX,
                        restY = restY,
                        currentOffset = dragOffset,
                        dragAmount = dragAmount,
                        hostW = hostW,
                        hostH = hostH,
                        panelW = barW,
                        panelH = barH,
                        keepInsidePx = 48f * density.density,
                        out = clampOut,
                    )
                }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .systemHoverIcon(context)
            .clip(capsuleShape)
            .then(
                if (vm?.blurBackground == true && hazeState != null) {
                    Modifier.hazeEffect(
                        state = hazeState,
                        style = Glass.popupStyle(vm.popupPanelOpacity),
                    )
                } else {
                    Modifier.background(Morandi.panel.copy(alpha = vm?.popupPanelOpacity ?: 0.94f))
                }
            )
            .glassBorder(capsuleShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 属性展开/收起时内容宽高都会变: 在这里统一做尺寸过渡。
        // revoResize 的 alignment 参数 (默认左上) 决定内容在动画尺寸里怎么摆,
        // 必须显式给"顶部居中", 否则收起时第一行会先跳到左边再缩回去。
        Box(
            modifier = Modifier.revoResize(alignment = Alignment.TopCenter, durationMillis = 265),
        ) {
            content()
        }
    }
}

@Composable
fun ToolFloatChip(
    label: String,
    icon: Painter? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .pressScale(press)
            .clip(Theme.cornerShape(8.dp))
            .background(
                when {
                    selected -> Morandi.accent
                    danger -> Morandi.error.copy(alpha = 0.16f)
                    else -> Morandi.panelHi
                }
            )
            .clickable(press, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    painter = icon,
                    contentDescription = null,
                    tint = if (selected) Morandi.onAccent else if (danger) Morandi.error else Morandi.accent,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                label,
                color = if (selected) Morandi.onAccent else if (danger) Morandi.error else Morandi.text,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
fun <T> ToolFloatSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    RevoSelectionTrack(
        selectedKey = options.indexOfFirst { it.first == selected }.takeIf { it >= 0 },
        modifier = modifier
            .clip(Theme.cornerShape(8.dp))
            .background(Morandi.panelHi)
            .padding(2.dp),
        color = Morandi.accent,
        cornerRadius = Theme.corner(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, (key, label) ->
                val isSel = selected == key
                val press = remember { MutableInteractionSource() }
                val tint by animateColorAsState(
                    if (isSel) Morandi.onAccent else Morandi.subText,
                    Motion.colorSpec(),
                    label = "toolSegmentText",
                )
                Box(
                    modifier = Modifier
                        .selectionTarget(index)
                        .pressScale(press)
                        .clip(Theme.cornerShape(6.dp))
                        .clickable(press, indication = null) { onSelect(key) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                        color = tint,
                    )
                }
            }
        }
    }
}

@Composable
fun ToolFloatSlider(
    label: String,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    value: Float,
    onValue: (Float) -> Unit,
    modifier: Modifier = Modifier,
    labelWidth: Dp? = null,
    onRelease: (() -> Unit)? = null,
    /**
     * 对数刻度: 与画笔大小滑杆同一套算法 (value = exp(ln(min) + f·(ln(max)-ln(min))))。
     *
     * 为什么需要: 液化笔刷 8..300px 用线性刻度时, 8~40px 这段挤在滑杆最左边一小截, 调不精细;
     * 画笔大小滑杆早就用对数刻度 (KisLogarithmicSliderSpinBox 同款), 小尺寸给细分辨率、
     * 大尺寸给粗分辨率。液化也照这个来。
     */
    logScale: Boolean = false,
) {
    var showDialog by remember { mutableStateOf(false) }
    val span = maxOf(0.001f, range.endInclusive - range.start)
    val logMin = kotlin.math.ln(range.start.coerceAtLeast(1e-3f))
    val logSpan = (kotlin.math.ln(range.endInclusive.coerceAtLeast(range.start + 1e-3f)) - logMin)
        .coerceAtLeast(1e-6f)
    fun fractionOf(v: Float): Float = if (logScale) {
        ((kotlin.math.ln(v.coerceIn(range.start, range.endInclusive).coerceAtLeast(1e-3f)) - logMin) / logSpan)
            .coerceIn(0f, 1f)
    } else {
        ((v - range.start) / span).coerceIn(0f, 1f)
    }
    fun valueOf(f: Float): Float = if (logScale) {
        kotlin.math.exp(logMin + f * logSpan).coerceIn(range.start, range.endInclusive)
    } else {
        range.start + f * span
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            color = Morandi.subText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            modifier = if (labelWidth != null) Modifier.widthIn(min = labelWidth) else Modifier,
        )
        RevoSlider(
            value = fractionOf(value),
            onValueChange = { frac -> onValue(valueOf(frac)) },
            onValueChangeFinished = onRelease,
            modifier = Modifier.weight(1f).height(20.dp),
        )
        Box(
            modifier = Modifier
                .widthIn(min = 36.dp)
                .clip(Theme.cornerShape(4.dp))
                .background(Morandi.panelHi.copy(alpha = 0.7f))
                .noRippleClickable { showDialog = true }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                valueText,
                color = Morandi.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }

    if (showDialog) {
        val suffix = when {
            valueText.endsWith("px") -> "px"
            valueText.endsWith("%") -> "%"
            valueText.endsWith("°") -> "°"
            else -> ""
        }
        NumericValueInputDialog(
            label = label,
            currentValue = value,
            min = range.start,
            max = range.endInclusive,
            unitSuffix = suffix,
            onValueConfirmed = { confirmed ->
                onValue(confirmed)
                onRelease?.invoke()
            },
            onDismiss = { showDialog = false }
        )
    }
}
