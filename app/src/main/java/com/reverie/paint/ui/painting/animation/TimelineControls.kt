/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationAddKeyframe
import com.reverie.paint.core.animationApplyOnionSkin
import com.reverie.paint.core.animationCyclePlaybackMode
import com.reverie.paint.core.animationSetPreviousFrameReference
import com.reverie.paint.core.previousFrameReference
import com.reverie.paint.core.animationEndFlipPeek
import com.reverie.paint.core.animationEndTemporaryOnionSkin
import com.reverie.paint.core.animationRemoveKeyframe
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationStartFlipPeek
import com.reverie.paint.core.animationStartTemporaryOnionSkin
import com.reverie.paint.core.animationToggleFrameSelection
import com.reverie.paint.core.animationTogglePlay
import com.reverie.paint.core.animationToggleShiftTrace
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.TimelineViewMode
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 时间轴底部常态控制条。
 * 包含播放/跳转/循环/洋葱皮与翻帧比对/增删复制帧/多选切换/设置入口。
 * 针对手机竖屏自适应：左侧动作按钮水平平滑滚动无裁切，右侧状态指示与设置入口固定可见。
 */
@Composable
internal fun TimelineControls(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    onToggleSettings: () -> Unit = { vm.anim.toolbarExpanded = !vm.anim.toolbarExpanded },
) {
    val config = LocalConfiguration.current
    val isPortrait = config.screenWidthDp < config.screenHeightDp || config.screenWidthDp < 600
    val playing = vm.anim.isPlaying

    val isFloating = vm.floatingUiConfig.enabled

    Row(
        modifier = modifier.padding(horizontal = if (isFloating) 12.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧可滚动动作工具组 (包含播放控制、透光台/洋葱皮、关键帧增删及多选)
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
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
            }

            // 上一帧 (点击跳上一帧, 长按110ms极速进入翻帧比对)
            val flipActive = vm.anim.isFlipPeeking
            val prevBg by animateColorAsState(
                targetValue = if (flipActive) Morandi.accent.copy(alpha = 0.28f)
                else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
                animationSpec = spring(stiffness = 500f),
                label = "prevBtnBg",
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(prevBg)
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

            // 三态播放模式: 循环 / 往返 / 单次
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

            // 视图模式一键切换 (翻书视图 <-> 多轨时间轴)
            val isFlipbook = vm.anim.timelineViewMode == TimelineViewMode.FLIPBOOK
            GlyphButton(
                onClick = {
                    vm.anim.timelineViewMode = if (isFlipbook) {
                        TimelineViewMode.TIMELINE
                    } else {
                        TimelineViewMode.FLIPBOOK
                    }
                },
                active = isFlipbook,
            ) {
                val glyphColor = if (isFlipbook) Morandi.accent else Morandi.text
                if (isFlipbook) drawGlyphMultiTrack(glyphColor) else drawGlyphFlipbook(glyphColor)
            }

            // X-sheet 摄影表视图开关 (纵向曝光表; 再点一次回到多轨时间轴)
            val isXSheet = vm.anim.timelineViewMode == TimelineViewMode.XSHEET
            val xsheetLabel = stringResource(R.string.anim_view_xsheet)
            GlyphButton(
                onClick = {
                    vm.anim.timelineViewMode = if (isXSheet) {
                        TimelineViewMode.TIMELINE
                    } else {
                        TimelineViewMode.XSHEET
                    }
                },
                active = isXSheet,
                modifier = Modifier.semantics { contentDescription = xsheetLabel },
            ) {
                drawGlyphXSheet(if (isXSheet) Morandi.accent else Morandi.text)
            }

            // 分组微线
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(18.dp)
                    .background(Morandi.border.copy(alpha = 0.5f)),
            )

            // 洋葱皮快捷开关 (点击常开/关, 长按临时透光)
            val onionActive = vm.anim.onionSkin || vm.anim.isTemporaryOnionSkin
            val onionBg by animateColorAsState(
                targetValue = if (onionActive) Morandi.accent.copy(alpha = 0.28f)
                else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
                animationSpec = spring(stiffness = 500f),
                label = "onionBtnBg",
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(onionBg)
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

            // 透光台对位快捷开关 (Shift & Trace)
            GlyphButton(
                onClick = { vm.animationToggleShiftTrace() },
                active = vm.anim.shiftTraceActive,
            ) {
                drawGlyphShiftTrace()
            }

            // 分组微线
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(18.dp)
                    .background(Morandi.border.copy(alpha = 0.5f)),
            )

            if (!vm.anim.manualKeyframes) {
                GlyphTextButton(text = stringResource(R.string.anim_new_keyframe), onClick = { vm.animationAddKeyframe(duplicate = false) }) { drawGlyphPlus() }
            }
            GlyphTextButton(text = stringResource(R.string.anim_duplicate_frame), onClick = { vm.animationAddKeyframe(duplicate = true) }) { drawGlyphDuplicate() }
            GlyphTextButton(text = stringResource(R.string.anim_delete_frame), onClick = { vm.animationRemoveKeyframe() }) { drawGlyphTrash() }

            // 多选模式开关
            GlyphTextButton(
                text = stringResource(R.string.anim_multi_select),
                onClick = {
                    vm.anim.isMultiSelectMode = true
                    vm.animationToggleFrameSelection(vm.anim.currentTime)
                },
                draw = { drawGlyphSelect() },
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        // 右侧固定状态信息 (手机竖屏紧凑显示, 宽屏全量显示)
        Text(
            text = if (isPortrait) stringResource(R.string.anim_status_compact, vm.anim.framerate, vm.anim.currentTime + 1, vm.anim.length)
            else stringResource(R.string.anim_status_full, vm.anim.framerate, vm.anim.length, vm.anim.currentTime + 1),
            color = Morandi.subText,
            fontSize = if (isPortrait) 9.5.sp else 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.width(6.dp))

        // 右侧固定设置入口
        GlyphButton(onClick = onToggleSettings) {
            if (vm.anim.toolbarExpanded) drawGlyphClose() else drawGlyphSettings()
        }
    }
}
