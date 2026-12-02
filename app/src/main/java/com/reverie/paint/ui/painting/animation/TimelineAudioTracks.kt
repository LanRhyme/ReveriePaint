/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationMoveAudioClip
import com.reverie.paint.core.animationRemoveAudio
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetAudioVolume
import com.reverie.paint.core.animationToggleAudioMute
import com.reverie.paint.core.animationTrimAudioClipLeft
import com.reverie.paint.core.animationTrimAudioClipRight
import com.reverie.paint.core.scrubAudioAtFrame
import com.reverie.paint.model.AnimationAudioClips
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.glassBorder
import com.reverie.paint.model.AudioClip
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.abs
import kotlin.math.roundToInt

private val AUDIO_ROW_H = 34.dp
private val AUDIO_CONTAINER_MAX_H = 96.dp

private const val AUDIO_GESTURE_SEEK = 0
private const val AUDIO_GESTURE_MOVE = 1
private const val AUDIO_GESTURE_TRIM_LEFT = 2
private const val AUDIO_GESTURE_TRIM_RIGHT = 3

/**
 * 内嵌式多轨音频区域 (位于 TIMELINE 模式轨道区正下方):
 * 与图层轨道共享 [trackHeaderW]、[vm.anim.scrollPx]、[vm.anim.frameWidthPx]。
 * 支持波形裁剪渲染、左右边缘修剪、水平拖拽移动、静音切换与音量/删除弹出菜单。
 */
@Composable
internal fun TimelineAudioTracks(
    vm: PaintViewModel,
    trackHeaderW: Dp,
    modifier: Modifier = Modifier,
) {
    val clips = vm.anim.audioClips
    if (clips.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = AUDIO_CONTAINER_MAX_H)
            .verticalScroll(rememberScrollState()),
    ) {
        // 顶部发丝分隔线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(Morandi.border.copy(alpha = 0.5f)),
        )
        clips.forEach { clip ->
            AudioTrackRow(
                vm = vm,
                clip = clip,
                trackHeaderW = trackHeaderW,
            )
        }
    }
}

@Composable
private fun AudioTrackRow(
    vm: PaintViewModel,
    clip: AudioClip,
    trackHeaderW: Dp,
) {
    val density = LocalDensity.current
    val liveHaptics = rememberUpdatedState(LocalHapticFeedback.current)

    var showOptionsMenu by remember(clip.name) { mutableStateOf(false) }
    var showRemoveConfirm by remember(clip.name) { mutableStateOf(false) }
    var previewClip by remember(clip.name) { mutableStateOf<AudioClip?>(null) }

    val displayClip = previewClip ?: clip
    val shortName = remember(clip.name) {
        val base = clip.name.substringAfterLast('/')
        base.substringBeforeLast('.').ifBlank { base }
    }
    val waveform = vm.anim.audioWaveforms[clip.name].orEmpty()
    val frameW = vm.anim.frameWidthPx
    val scrollX = vm.anim.scrollPx
    val currentTime = vm.anim.currentTime

    val edgeHitPx = with(density) { 18.dp.toPx() }
    val barStepPx = with(density) { 3.dp.toPx() }
    val barStrokeW = with(density) { 1.8.dp.toPx() }
    val clipCornerPx = with(density) { 6.dp.toPx() }
    val handleVisualW = with(density) { 4.dp.toPx() }
    val clipBorderStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
    val isCompactHeader = trackHeaderW < 82.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(AUDIO_ROW_H)
            .background(Morandi.panel.copy(alpha = 0.35f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧音频轨道头 (宽度严格对齐 trackHeaderW)
        Box(
            modifier = Modifier
                .width(trackHeaderW)
                .fillMaxHeight()
                .padding(horizontal = if (isCompactHeader) 3.dp else 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isCompactHeader) 2.dp else 4.dp),
            ) {
                if (!isCompactHeader) {
                    val waveColor = if (displayClip.muted) Morandi.subText.copy(alpha = 0.45f) else Morandi.accent
                    Canvas(modifier = Modifier.size(12.dp)) {
                        drawGlyphAudioWave(waveColor)
                    }
                }
                Text(
                    text = shortName,
                    color = if (displayClip.muted) Morandi.subText.copy(alpha = 0.55f) else Morandi.text.copy(alpha = 0.90f),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 静音切换按钮
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            if (displayClip.muted) Morandi.error.copy(alpha = 0.18f)
                            else Color.Transparent,
                        )
                        .clickable { vm.animationToggleAudioMute(clip.name) },
                    contentAlignment = Alignment.Center,
                ) {
                    val volColor = if (displayClip.muted) Morandi.error else Morandi.icon
                    Canvas(modifier = Modifier.size(13.dp)) {
                        if (displayClip.muted) drawGlyphVolumeOff(volColor) else drawGlyphVolumeOn(volColor)
                    }
                }
                // 音量 / 删除菜单按钮
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .clickable { showOptionsMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val dotColor = Morandi.subText
                    Canvas(modifier = Modifier.size(12.dp)) {
                        drawGlyphMoreDots(dotColor)
                    }
                }
            }

            if (showOptionsMenu) {
                AudioTrackOptionsPopup(
                    clip = clip,
                    shortName = shortName,
                    onVolumeChange = { vol -> vm.animationSetAudioVolume(clip.name, vol) },
                    onToggleMute = { vm.animationToggleAudioMute(clip.name) },
                    onRequestRemove = {
                        showOptionsMenu = false
                        showRemoveConfirm = true
                    },
                    onDismiss = { showOptionsMenu = false },
                )
            }
        }

        // 轨道头与波形区分界发丝线
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(Morandi.border.copy(alpha = 0.50f)),
        )

        // 右侧波形轨道区 (同步 scrollPx & frameWidthPx)
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds()
                .pointerInput(vm, clip.name) {
                    val slop = viewConfiguration.touchSlop
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val downX = down.position.x
                            val downClip = vm.anim.audioClips.firstOrNull { it.name == clip.name } ?: continue
                            val fw = vm.anim.frameWidthPx
                            val sc = vm.anim.scrollPx
                            val leftX = downClip.startFrame * fw - sc
                            val rightX = (downClip.startFrame + downClip.durationFrames) * fw - sc

                            val distLeft = abs(downX - leftX)
                            val distRight = abs(downX - rightX)
                            val gestureMode = when {
                                vm.anim.isPlaying -> AUDIO_GESTURE_SEEK
                                distLeft <= edgeHitPx && distLeft <= distRight -> AUDIO_GESTURE_TRIM_LEFT
                                distRight <= edgeHitPx -> AUDIO_GESTURE_TRIM_RIGHT
                                downX in leftX..rightX -> AUDIO_GESTURE_MOVE
                                else -> AUDIO_GESTURE_SEEK
                            }

                            var dragged = false
                            var lastDeltaF = 0
                            var lastNewStart = downClip.startFrame
                            var lastNewDur = downClip.durationFrames
                            var lastScrubFrame = Int.MIN_VALUE

                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val c = pressed.firstOrNull { it.id == down.id } ?: pressed.first()
                                val dx = c.position.x - downX
                                if (!dragged && abs(dx) > slop) {
                                    dragged = true
                                    if (gestureMode != AUDIO_GESTURE_SEEK) {
                                        liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                                if (dragged) {
                                    val liveFw = vm.anim.frameWidthPx
                                    val deltaF = (dx / liveFw).roundToInt()
                                    when (gestureMode) {
                                        AUDIO_GESTURE_TRIM_LEFT -> {
                                            if (deltaF != lastDeltaF) {
                                                lastDeltaF = deltaF
                                                previewClip = AnimationAudioClips
                                                    .withTrimLeft(listOf(downClip), downClip.name, deltaF)
                                                    .firstOrNull()
                                                liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                        AUDIO_GESTURE_TRIM_RIGHT -> {
                                            val maxDur = (downClip.sourceDurationFrames - downClip.trimOffsetFrames)
                                                .coerceAtLeast(1)
                                            val newDur = (downClip.durationFrames + deltaF).coerceIn(1, maxDur)
                                            if (newDur != lastNewDur) {
                                                lastNewDur = newDur
                                                previewClip = downClip.copy(durationFrames = newDur)
                                                liveHaptics.value.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                        AUDIO_GESTURE_MOVE -> {
                                            val newStart = (downClip.startFrame + deltaF).coerceAtLeast(0)
                                            if (newStart != lastNewStart) {
                                                lastNewStart = newStart
                                                previewClip = downClip.copy(startFrame = newStart)
                                            }
                                        }
                                        AUDIO_GESTURE_SEEK -> {
                                            val f = ((vm.anim.scrollPx + c.position.x) / liveFw).toInt().coerceAtLeast(0)
                                            if (f != lastScrubFrame) {
                                                lastScrubFrame = f
                                                vm.animationSeek(f)
                                                vm.scrubAudioAtFrame(f)
                                            }
                                        }
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            }

                            previewClip = null
                            if (!dragged) {
                                val f = ((vm.anim.scrollPx + downX) / vm.anim.frameWidthPx).toInt().coerceAtLeast(0)
                                vm.animationSeek(f)
                                vm.scrubAudioAtFrame(f)
                            } else {
                                when (gestureMode) {
                                    AUDIO_GESTURE_TRIM_LEFT -> {
                                        if (lastDeltaF != 0) {
                                            vm.animationTrimAudioClipLeft(clip.name, lastDeltaF)
                                        }
                                    }
                                    AUDIO_GESTURE_TRIM_RIGHT -> {
                                        if (lastNewDur != downClip.durationFrames) {
                                            vm.animationTrimAudioClipRight(clip.name, lastNewDur)
                                        }
                                    }
                                    AUDIO_GESTURE_MOVE -> {
                                        if (lastNewStart != downClip.startFrame) {
                                            vm.animationMoveAudioClip(clip.name, lastNewStart)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
        ) {
            val clipLeftX = displayClip.startFrame * frameW - scrollX
            val clipW = (displayClip.durationFrames * frameW).coerceAtLeast(8f)
            val clipRightX = clipLeftX + clipW
            val topY = 3.dp.toPx()
            val barH = (size.height - topY * 2f).coerceAtLeast(6f)
            val muted = displayClip.muted

            // 仅在可视区间内绘制音频块与波形
            if (clipRightX > 0f && clipLeftX < size.width) {
                val visLeft = clipLeftX.coerceAtLeast(-clipCornerPx)
                val visRight = clipRightX.coerceAtMost(size.width + clipCornerPx)
                val visW = (visRight - visLeft).coerceAtLeast(2f)

                val fillColor = if (muted) {
                    Morandi.subText.copy(alpha = 0.16f)
                } else {
                    Morandi.accent.copy(alpha = 0.24f)
                }
                val strokeColor = if (muted) {
                    Morandi.subText.copy(alpha = 0.35f)
                } else {
                    Morandi.accent.copy(alpha = 0.72f)
                }

                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(visLeft, topY),
                    size = Size(visW, barH),
                    cornerRadius = CornerRadius(clipCornerPx, clipCornerPx),
                )
                drawRoundRect(
                    color = strokeColor,
                    topLeft = Offset(visLeft, topY),
                    size = Size(visW, barH),
                    cornerRadius = CornerRadius(clipCornerPx, clipCornerPx),
                    style = clipBorderStroke,
                )

                // 波形绘制: 按 [trimOffsetFrames .. trimOffsetFrames + durationFrames] / sourceDurationFrames 精确切片
                val midY = topY + barH / 2f
                val maxAmpH = barH * 0.42f * displayClip.volume.coerceIn(0.15f, 1f)
                val waveColor = if (muted) {
                    Morandi.subText.copy(alpha = 0.32f)
                } else {
                    Morandi.accent.copy(alpha = 0.85f)
                }

                if (waveform.isNotEmpty()) {
                    val srcFrames = displayClip.sourceDurationFrames
                        .coerceAtLeast(displayClip.trimOffsetFrames + displayClip.durationFrames)
                        .coerceAtLeast(1)
                    val drawStartX = maxOf(clipLeftX + handleVisualW + 2f, 0f)
                    val drawEndX = minOf(clipRightX - handleVisualW - 2f, size.width)
                    if (drawEndX > drawStartX) {
                        var bx = drawStartX
                        while (bx <= drawEndX) {
                            val relFrac = ((bx - clipLeftX) / clipW).coerceIn(0f, 1f)
                            val srcFrame = displayClip.trimOffsetFrames + relFrac * displayClip.durationFrames
                            val waveFrac = (srcFrame / srcFrames.toFloat()).coerceIn(0f, 1f)
                            val idx = (waveFrac * (waveform.size - 1)).roundToInt().coerceIn(0, waveform.lastIndex)
                            val amp = waveform[idx].coerceIn(0f, 1f)
                            val halfH = (amp * maxAmpH).coerceAtLeast(1.2f)
                            drawLine(
                                color = waveColor,
                                start = Offset(bx, midY - halfH),
                                end = Offset(bx, midY + halfH),
                                strokeWidth = barStrokeW,
                                cap = StrokeCap.Round,
                            )
                            bx += barStepPx
                        }
                    }
                } else {
                    // 波形尚未提取完成时的中轴线占位
                    val lineL = maxOf(clipLeftX + 6f, 0f)
                    val lineR = minOf(clipRightX - 6f, size.width)
                    if (lineR > lineL) {
                        drawLine(
                            color = waveColor.copy(alpha = 0.45f),
                            start = Offset(lineL, midY),
                            end = Offset(lineR, midY),
                            strokeWidth = 1.4f,
                        )
                    }
                }

                // 左右修剪边缘小手柄
                val gripH = barH * 0.54f
                val gripTop = midY - gripH / 2f
                val gripColor = if (muted) Morandi.subText.copy(alpha = 0.55f) else Morandi.accentHi
                if (clipLeftX in -handleVisualW..(size.width + handleVisualW)) {
                    drawRoundRect(
                        color = gripColor,
                        topLeft = Offset(clipLeftX + 1.5f, gripTop),
                        size = Size(handleVisualW, gripH),
                        cornerRadius = CornerRadius(handleVisualW / 2f, handleVisualW / 2f),
                    )
                }
                if (clipRightX in -handleVisualW..(size.width + handleVisualW)) {
                    drawRoundRect(
                        color = gripColor,
                        topLeft = Offset(clipRightX - handleVisualW - 1.5f, gripTop),
                        size = Size(handleVisualW, gripH),
                        cornerRadius = CornerRadius(handleVisualW / 2f, handleVisualW / 2f),
                    )
                }
            }

            // 对齐播放头竖线
            val headX = currentTime * frameW + frameW / 2f - scrollX
            if (headX in -2f..(size.width + 2f)) {
                drawLine(
                    color = Morandi.accent,
                    start = Offset(headX, 0f),
                    end = Offset(headX, size.height),
                    strokeWidth = 2f,
                )
            }
        }
    }

    if (showRemoveConfirm) {
        val dlgShape = RoundedCornerShape(16.dp)
        Dialog(onDismissRequest = { showRemoveConfirm = false }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(dlgShape)
                    .background(Morandi.panel)
                    .glassBorder(dlgShape)
                    .padding(20.dp),
            ) {
                Text(
                    text = stringResource(R.string.anim_audio_remove_title),
                    color = Morandi.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.anim_audio_remove_message, shortName),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = { showRemoveConfirm = false },
                        textColor = Morandi.subText,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.anim_audio_remove_confirm),
                        onClick = {
                            showRemoveConfirm = false
                            vm.animationRemoveAudio(clip.name)
                        },
                        containerColor = Morandi.error,
                        contentColor = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioTrackOptionsPopup(
    clip: AudioClip,
    shortName: String,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onRequestRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    var localVol by remember(clip.name, clip.volume) { mutableFloatStateOf(clip.volume) }

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(8, -110),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .width(204.dp)
                .clip(shape)
                .background(Morandi.panelHi.copy(alpha = 0.97f))
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f)),
                    ),
                    shape = shape,
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = shortName,
                color = Morandi.text,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.anim_audio_volume),
                    color = Morandi.subText,
                    fontSize = 11.sp,
                )
                Text(
                    text = "${(localVol * 100f).roundToInt()}%",
                    color = Morandi.text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            ReSlider(
                value = localVol,
                onValue = { localVol = it.coerceIn(0f, 1f) },
                onRelease = { onVolumeChange(localVol) },
                modifier = Modifier.fillMaxWidth(),
                height = 18,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (clip.muted) {
                        stringResource(R.string.anim_audio_unmute)
                    } else {
                        stringResource(R.string.anim_audio_mute)
                    },
                    color = Morandi.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            onToggleMute()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                Text(
                    text = stringResource(R.string.anim_audio_remove_confirm),
                    color = Morandi.error,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onRequestRemove)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}
