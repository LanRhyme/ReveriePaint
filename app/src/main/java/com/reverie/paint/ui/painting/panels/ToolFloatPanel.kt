/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.painter.Painter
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.studio.paintingToolPanelDrag
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.systemHoverIcon

import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingToolFloatChip
import com.reverie.paint.studio.PaintingToolFloatSlider
import com.reverie.paint.studio.PaintingToolFloatPanel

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
    val maxCapsuleW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 16)
        .coerceAtLeast(240).dp
    PaintingToolFloatPanel(
        modifier = modifier
            .widthIn(max = maxCapsuleW)
            .paintingToolPanelDrag(
                hostWidth = vm?.floatingHostWidthPx ?: 0f,
                hostHeight = vm?.floatingHostHeightPx ?: 0f,
                landscape = vm?.isLandscapeMode ?: true,
            )
            .reportUiSlot(vm, slot),
        opacity = vm?.popupPanelOpacity ?: 0.94f,
        hover = Modifier.systemHoverIcon(context),
        background = if (vm?.blurBackground == true && hazeState != null) {
            Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(vm.popupPanelOpacity))
        } else null,
        content = content,
    )
}

@Composable
fun ToolFloatChip(
    label: String,
    icon: Painter? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) = PaintingToolFloatChip(label, icon, selected, danger, onClick)

@Composable
fun <T> ToolFloatSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(Theme.cornerShape(8.dp))
            .background(Morandi.panelHi)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (key, label) ->
            val isSel = selected == key
            var pressed by remember { mutableStateOf(false) }
            val scale by animateFloatAsState(
                if (pressed) 0.94f else 1f,
                Motion.springSpec(dampingRatio = 0.6f, stiffness = 500f),
                label = "segScale",
            )

            Box(
                modifier = Modifier
                    .scale(scale)
                    .clip(Theme.cornerShape(6.dp))
                    .background(if (isSel) Morandi.accent else Color.Transparent)
                    .pointerInput(key) {
                        detectTapGestures(
                            onPress = {
                                pressed = true
                                tryAwaitRelease()
                                pressed = false
                            },
                            onTap = { onSelect(key) }
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSel) Morandi.onAccent else Morandi.subText,
                )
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
    PaintingToolFloatSlider(
        label, valueText, range, value, onValue, modifier, labelWidth, onRelease, logScale,
        onEdit = { showDialog = true },
    )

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
