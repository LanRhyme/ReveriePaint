/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.pauseCountdown
import com.reverie.paint.core.persistCountdownWindowState
import com.reverie.paint.core.reapplyCountdownAnchor
import com.reverie.paint.core.resetCountdown
import com.reverie.paint.core.resumeCountdown
import com.reverie.paint.core.startCountdown
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.isFloatingWindowUnpositioned
import com.reverie.paint.ui.components.ReChip
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun CountdownTimerWindow(
    vm: PaintViewModel,
    onClose: () -> Unit,
    opacity: Float,
    hazeState: HazeState?,
) {
    var customMinutes by remember { mutableStateOf("") }
    var minutesFocused by remember { mutableStateOf(false) }
    var pinnedOpen by remember { mutableStateOf(false) }
    // 输入框聚焦期间屏蔽画布快捷键: layer_delete 默认绑了 Backspace, 不屏蔽会把退格当删图层
    if (minutesFocused) TextInputGuard(vm)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val expanded = hovered || pinnedOpen
    val shape = Theme.cornerShape(14.dp)
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val maxScreenW = (configuration.screenWidthDp - 16).coerceAtLeast(156).dp
    val targetWidth = minOf(if (expanded) 224.dp else 156.dp, maxScreenW)
    val panelWidth by animateDpAsState(targetWidth, tween(180), label = "countdownWidth")
    var isDragging by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .zIndex(79f)
            .offset {
                val unpositioned = isFloatingWindowUnpositioned(vm.countdownWindowX, vm.countdownWindowY)
                val x = if (!unpositioned) {
                    vm.countdownWindowX.roundToInt()
                } else {
                    val curW = if (vm.countdownWindowWidth > 0f) vm.countdownWindowWidth else with(density) { 156.dp.toPx() }
                    ((screenWidthPx - curW) / 2f).coerceAtLeast(0f).roundToInt()
                }
                val y = if (!unpositioned) {
                    vm.countdownWindowY.roundToInt()
                } else {
                    val curH = if (vm.countdownWindowHeight > 0f) vm.countdownWindowHeight else with(density) { 42.dp.toPx() }
                    ((screenHeightPx - curH) / 2f).coerceAtLeast(0f).roundToInt()
                }
                IntOffset(x.coerceAtLeast(0), y.coerceAtLeast(0))
            }
            .width(panelWidth)
            .reportUiSlot(vm, UiPanelSlot.COUNTDOWN_TIMER_WINDOW)
            .hoverable(interactionSource)
            .animateContentSize(tween(180))
            .onSizeChanged { size ->
                vm.countdownWindowWidth = size.width.toFloat()
                vm.countdownWindowHeight = size.height.toFloat()
                if (!isDragging) {
                    vm.reapplyCountdownAnchor(density.density)
                }
            }
            .clip(shape)
            .evadablePanelSurface(
                vm = vm,
                slot = UiPanelSlot.COUNTDOWN_TIMER_WINDOW,
                shape = shape,
                baseOpacity = opacity,
                hazeState = hazeState,
            )
            .evadablePanelContent(vm, UiPanelSlot.COUNTDOWN_TIMER_WINDOW)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            isDragging = true
                            if (isFloatingWindowUnpositioned(vm.countdownWindowX, vm.countdownWindowY)) {
                                val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
                                val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
                                val curW = if (vm.countdownWindowWidth > 0f) vm.countdownWindowWidth else with(density) { 156.dp.toPx() }
                                val curH = if (vm.countdownWindowHeight > 0f) vm.countdownWindowHeight else with(density) { 42.dp.toPx() }
                                vm.countdownWindowX = ((hostW - curW) / 2f).coerceAtLeast(0f)
                                vm.countdownWindowY = ((hostH - curH) / 2f).coerceAtLeast(0f)
                            }
                        },
                        onDragEnd = {
                            isDragging = false
                            vm.persistCountdownWindowState(updateAnchor = true)
                        },
                        onDragCancel = {
                            isDragging = false
                            vm.persistCountdownWindowState(updateAnchor = true)
                        },
                    ) { change, drag ->
                        change.consume()
                        val hostW = vm.floatingHostWidthPx.takeIf { it > 0f } ?: screenWidthPx
                        val hostH = vm.floatingHostHeightPx.takeIf { it > 0f } ?: screenHeightPx
                        val maxX = (hostW - vm.countdownWindowWidth).coerceAtLeast(0f)
                        val maxY = (hostH - vm.countdownWindowHeight).coerceAtLeast(0f)
                        vm.countdownWindowX = (vm.countdownWindowX + drag.x).coerceIn(0f, maxX)
                        vm.countdownWindowY = (vm.countdownWindowY + drag.y).coerceIn(0f, maxY)
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ReIconButton(
                icon = R.drawable.ic_countdown,
                desc = stringResource(R.string.countdown_title),
                onTap = { pinnedOpen = !pinnedOpen },
                modifier = Modifier.size(22.dp),
                iconSize = 14.dp,
                tint = Morandi.accent,
            )
            if (expanded) {
                Text(
                    text = stringResource(R.string.countdown_title),
                    color = Morandi.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Text(
                    text = formatCountdown(vm.countdownRemainingMs),
                    color = if (vm.countdownRunning) Morandi.accent else Morandi.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(Theme.cornerShape(6.dp))
                    .clickable { pinnedOpen = !pinnedOpen },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = Morandi.subText,
                    modifier = Modifier.size(13.dp).rotate(if (expanded) 180f else 0f),
                )
            }
            ReIconButton(
                icon = R.drawable.ic_x,
                desc = stringResource(R.string.common_close),
                onTap = onClose,
                modifier = Modifier.size(22.dp),
                iconSize = 13.dp,
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(120)) + expandVertically(tween(160)),
            exit = fadeOut(tween(90)) + shrinkVertically(tween(140)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HorizontalDivider(color = Morandi.hairline, thickness = 0.5.dp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(10.dp))
                        .background(Morandi.panelHi.copy(alpha = 0.55f))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = formatCountdown(vm.countdownRemainingMs),
                        color = if (vm.countdownRunning) Morandi.accent else Morandi.text,
                        fontSize = 26.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.Center,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val activeMinutes = if (vm.countdownRunning) (vm.countdownRemainingMs + 59_999L) / 60_000L else -1L
                    listOf(1L, 3L, 5L).forEach { minutes ->
                        ReChip(
                            text = stringResource(R.string.countdown_minutes, minutes),
                            selected = activeMinutes == minutes,
                            onTap = { vm.startCountdown(minutes) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                val customValid = customMinutes.toLongOrNull()?.let { it in 1L..999L } == true
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(Theme.cornerShape(10.dp))
                            .background(Morandi.panelHi.copy(alpha = 0.65f))
                            .border(1.dp, Morandi.hairline, Theme.cornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (customMinutes.isEmpty()) {
                            Text(
                                text = stringResource(R.string.countdown_custom_minutes),
                                color = Morandi.subText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = customMinutes,
                            onValueChange = { customMinutes = it.filter(Char::isDigit).take(3) },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Morandi.text,
                                fontSize = 13.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            cursorBrush = SolidColor(Morandi.accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { minutesFocused = it.isFocused },
                        )
                    }
                    ReTextButton(
                        text = stringResource(R.string.countdown_start),
                        onClick = { customMinutes.toLongOrNull()?.let(vm::startCountdown) },
                        primary = true,
                        enabled = customValid,
                        fontSize = 12.sp,
                    )
                }

                val hasTimer = vm.countdownRunning || vm.countdownRemainingMs > 0L
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(
                            if (vm.countdownRunning) R.string.countdown_pause else R.string.countdown_resume,
                        ),
                        onClick = { if (vm.countdownRunning) vm.pauseCountdown() else vm.resumeCountdown() },
                        primary = !vm.countdownRunning && hasTimer,
                        enabled = hasTimer,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    ReTextButton(
                        text = stringResource(R.string.countdown_reset),
                        onClick = vm::resetCountdown,
                        textColor = Morandi.subText,
                        enabled = hasTimer,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun formatCountdown(remainingMs: Long): String {
    val seconds = (remainingMs + 999L) / 1000L
    return "%02d:%02d".format(seconds / 60L, seconds % 60L)
}
