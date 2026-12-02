/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationAddKeyframe
import com.reverie.paint.core.animationApplyOnionSkin
import com.reverie.paint.core.animationCyclePlaybackMode
import com.reverie.paint.core.animationEndFlipPeek
import com.reverie.paint.core.animationEndTemporaryOnionSkin
import com.reverie.paint.core.animationRemoveKeyframe
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetPreviousFrameReference
import com.reverie.paint.core.animationStartFlipPeek
import com.reverie.paint.core.animationStartTemporaryOnionSkin
import com.reverie.paint.core.animationToggleFrameSelection
import com.reverie.paint.core.animationTogglePlay
import com.reverie.paint.core.animationToggleShiftTrace
import com.reverie.paint.core.previousFrameReference
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.TimelineViewMode
import com.reverie.paint.ui.components.LiquidSegmentedBar
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 时间轴底部常态控制条, 按宽度自适应两种形态:
 * - compact (竖屏窄屏): 单行 42dp —— 播放运输固定 | 帧操作+叠层+状态滚动 | 视图分段固定 | 设置固定
 * - 宽屏: 两行 60dp —— 第一行播放运输|帧操作|设置; 第二行视图分段|叠层|状态右对齐
 *
 * 两种形态下播放与视图切换都固定可见, 不随横向滚动隐藏; 竖屏不额外占用垂直空间。
 */
@Composable
internal fun TimelineControls(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onToggleSettings: () -> Unit = { vm.anim.toolbarExpanded = !vm.anim.toolbarExpanded },
) {
    val isFloating = vm.floatingUiConfig.enabled
    val pad = if (isFloating) 12.dp else 6.dp

    if (compact) {
        Row(
            modifier = modifier.padding(horizontal = pad).height(42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportGroup(vm)
            GroupDivider()
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                FrameOpsGroup(vm)
                OverlayGroup(vm)
                StatusText(vm, compact = true)
            }
            GroupDivider()
            ViewSegment(vm)
            Spacer(modifier = Modifier.width(4.dp))
            SettingsButton(vm, onToggleSettings)
        }
    } else {
        Column(
            modifier = modifier.padding(horizontal = pad, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(30.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransportGroup(vm)
                GroupDivider()
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    FrameOpsGroup(vm)
                }
                GroupDivider()
                SettingsButton(vm, onToggleSettings)
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(30.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ViewSegment(vm)
                GroupDivider()
                OverlayGroup(vm)
                Spacer(modifier = Modifier.weight(1f))
                StatusText(vm, compact = false)
            }
        }
    }
}

/** 播放运输组: 上一帧(长按翻帧比对)/播放/下一帧/三态播放模式 */
@Composable
private fun TransportGroup(vm: PaintViewModel) {
    val playing = vm.anim.isPlaying
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val flipActive = vm.anim.isFlipPeeking
        val prevBg by animateColorAsState(
            targetValue = if (flipActive) Morandi.accent.copy(alpha = 0.28f)
            else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
            animationSpec = spring(stiffness = 500f),
            label = "prevBtnBg",
        )
        val prevShape = RoundedCornerShape(8.dp)
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(prevShape)
                .background(prevBg)
                .border(
                    width = if (flipActive) 1.dp else 0.5.dp,
                    color = if (flipActive) Morandi.accent.copy(alpha = 0.45f) else Morandi.border.copy(alpha = 0.30f),
                    shape = prevShape,
                )
                .pointerInput(vm) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val up = withTimeoutOrNull(110L) {
                            waitForUpOrCancellation()
                        }
                        if (up == null) {
                            vm.animationStartFlipPeek()
                            waitForUpOrCancellation()
                            vm.animationEndFlipPeek()
                        } else {
                            vm.animationSeek((vm.anim.currentTime - 1).coerceAtLeast(0))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(16.dp)) { drawGlyphPrev() }
        }

        GlyphButton(onClick = { vm.animationTogglePlay() }) {
            if (playing) drawGlyphPause() else drawGlyphPlay()
        }

        GlyphButton(onClick = { vm.animationSeek(vm.anim.currentTime + 1) }) { drawGlyphNext() }

        val playbackMode = vm.anim.playbackMode
        IconButtonBox(
            onClick = { vm.animationCyclePlaybackMode() },
            active = playbackMode == AnimationPlaybackMode.PING_PONG,
        ) {
            when (playbackMode) {
                AnimationPlaybackMode.LOOP -> Icon(
                    painter = painterResource(R.drawable.ic_repeat_loop),
                    contentDescription = stringResource(R.string.anim_loop),
                    tint = Morandi.accent,
                    modifier = Modifier.size(16.dp),
                )
                AnimationPlaybackMode.PING_PONG -> {
                    val pingColor = Morandi.accent
                    Canvas(modifier = Modifier.size(16.dp)) {
                        drawGlyphPingPong(pingColor)
                    }
                }
                AnimationPlaybackMode.ONCE -> Icon(
                    painter = painterResource(R.drawable.ic_repeat_none),
                    contentDescription = stringResource(R.string.anim_single_play),
                    tint = Morandi.subText,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 帧操作组: 新建/复制/删除/多选 (手动建帧态额外含空白帧与旧帧参考) */
@Composable
private fun FrameOpsGroup(vm: PaintViewModel) {
    if (vm.anim.manualKeyframes) {
        GlyphTextButton(
            text = stringResource(R.string.anim_new_blank_keyframe),
            onClick = { vm.animationAddKeyframe(duplicate = false) },
        ) { drawGlyphPlus() }
        GlyphTextButton(
            text = stringResource(R.string.anim_previous_frame_reference),
            onClick = { vm.animationSetPreviousFrameReference(!vm.anim.previousFrameReference) },
            active = vm.anim.previousFrameReference,
        ) { drawGlyphOnionSkin() }
    } else {
        GlyphTextButton(
            text = stringResource(R.string.anim_new_keyframe),
            onClick = { vm.animationAddKeyframe(duplicate = false) },
        ) { drawGlyphPlus() }
    }
    GlyphTextButton(
        text = stringResource(R.string.anim_duplicate_frame),
        onClick = { vm.animationAddKeyframe(duplicate = true) },
    ) { drawGlyphDuplicate() }
    GlyphTextButton(
        text = stringResource(R.string.anim_delete_frame),
        onClick = { vm.animationRemoveKeyframe() },
    ) { drawGlyphTrash() }
    GlyphTextButton(
        text = stringResource(R.string.anim_multi_select),
        onClick = {
            vm.anim.isMultiSelectMode = true
            vm.animationToggleFrameSelection(vm.anim.currentTime)
        },
        draw = { drawGlyphSelect() },
    )
}

/** 叠层参考组: 洋葱皮 (长按临时透光) + 透光台对位 */
@Composable
private fun OverlayGroup(vm: PaintViewModel) {
    val onionActive = vm.anim.onionSkin || vm.anim.isTemporaryOnionSkin
    val onionBg by animateColorAsState(
        targetValue = if (onionActive) Morandi.accent.copy(alpha = 0.28f)
        else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
        animationSpec = spring(stiffness = 500f),
        label = "onionBtnBg",
    )
    val onionShape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(onionShape)
            .background(onionBg)
            .border(
                width = if (onionActive) 1.dp else 0.5.dp,
                color = if (onionActive) Morandi.accent.copy(alpha = 0.45f) else Morandi.border.copy(alpha = 0.30f),
                shape = onionShape,
            )
            .pointerInput(vm) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val up = withTimeoutOrNull(160L) {
                        waitForUpOrCancellation()
                    }
                    if (up == null) {
                        vm.animationStartTemporaryOnionSkin()
                        waitForUpOrCancellation()
                        vm.animationEndTemporaryOnionSkin()
                    } else {
                        vm.anim.onionSkin = !vm.anim.onionSkin
                        vm.animationApplyOnionSkin()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawGlyphOnionSkin() }
    }
    Spacer(modifier = Modifier.width(5.dp))
    GlyphButton(
        onClick = { vm.animationToggleShiftTrace() },
        active = vm.anim.shiftTraceActive,
    ) {
        drawGlyphShiftTrace()
    }
}

/** 视图分段: 多轨/翻书/摄影表 液态滑块直落 */
@Composable
private fun ViewSegment(vm: PaintViewModel) {
    val modes = listOf(
        TimelineViewMode.TIMELINE to R.string.anim_view_timeline,
        TimelineViewMode.FLIPBOOK to R.string.anim_view_flipbook,
        TimelineViewMode.XSHEET to R.string.anim_view_xsheet,
    )
    val selectedIdx = modes.indexOfFirst { it.first == vm.anim.timelineViewMode }.coerceAtLeast(0)
    LiquidSegmentedBar(
        count = modes.size,
        selectedIndex = selectedIdx,
        onSelect = { idx -> modes.getOrNull(idx)?.let { vm.anim.timelineViewMode = it.first } },
        modifier = Modifier.width(94.dp).height(30.dp),
        trackColor = Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
        pillColor = Morandi.accent.copy(alpha = 0.24f),
        trackCornerRadius = 8.dp,
        pillCornerRadius = 6.dp,
        trackPadding = 2.dp,
    ) { idx, isActive ->
        val (mode, descRes) = modes[idx]
        val label = stringResource(descRes)
        val iconColor = if (isActive) Morandi.accent else Morandi.text
        Canvas(
            modifier = Modifier
                .size(16.dp)
                .semantics { contentDescription = label },
        ) {
            when (mode) {
                TimelineViewMode.TIMELINE -> drawGlyphMultiTrack(iconColor)
                TimelineViewMode.FLIPBOOK -> drawGlyphFlipbook(iconColor)
                TimelineViewMode.XSHEET -> drawGlyphXSheet(iconColor)
                TimelineViewMode.BAR -> Unit
            }
        }
    }
}

@Composable
private fun SettingsButton(vm: PaintViewModel, onToggleSettings: () -> Unit) {
    GlyphButton(onClick = onToggleSettings) {
        if (vm.anim.toolbarExpanded) drawGlyphClose() else drawGlyphSettings()
    }
}

@Composable
private fun StatusText(vm: PaintViewModel, compact: Boolean) {
    val config = LocalConfiguration.current
    val isPortrait = config.screenWidthDp < config.screenHeightDp || config.screenWidthDp < 600
    Text(
        text = if (isPortrait || compact) {
            stringResource(R.string.anim_status_compact, vm.anim.framerate, vm.anim.currentTime + 1, vm.anim.length)
        } else {
            stringResource(R.string.anim_status_full, vm.anim.framerate, vm.anim.length, vm.anim.currentTime + 1)
        },
        color = Morandi.subText,
        fontSize = if (isPortrait) 9.5.sp else 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 分组微线: 统一间距与透明度 */
@Composable
private fun GroupDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(18.dp)
            .background(Morandi.border.copy(alpha = 0.5f)),
    )
}