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
import com.reverie.paint.ui.theme.Morandi
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 时间轴底部常态控制条 (两行分组, 职责清晰):
 * - 第一行: 播放运输组 (固定) | 帧操作组 (可滚动) | 设置入口 (固定)
 * - 第二行: 视图分段切换 (固定) | 叠层参考组 (洋葱皮/透光台) | 状态信息 (右对齐)
 *
 * 播放与视图切换永远可见, 不随横向滚动隐藏; 帧操作在窄屏下滚动但分组不变。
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

    Column(
        modifier = modifier.padding(horizontal = if (isFloating) 12.dp else 6.dp),
    ) {
        // ---- 第一行: 播放运输 | 帧操作 (滚动) | 设置 ----
        Row(
            modifier = Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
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
            }

            GroupDivider()

            // 帧操作组: 窄屏下水平滚动, 分组顺序不变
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

            GroupDivider()

            GlyphButton(onClick = onToggleSettings) {
                if (vm.anim.toolbarExpanded) drawGlyphClose() else drawGlyphSettings()
            }
        }

        // ---- 第二行: 视图分段 | 叠层参考 | 状态 ----
        Row(
            modifier = Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ViewModeButton(vm, TimelineViewMode.TIMELINE, R.string.anim_view_timeline) {
                    drawGlyphMultiTrack(it)
                }
                ViewModeButton(vm, TimelineViewMode.FLIPBOOK, R.string.anim_view_flipbook) {
                    drawGlyphFlipbook(it)
                }
                ViewModeButton(vm, TimelineViewMode.XSHEET, R.string.anim_view_xsheet) {
                    drawGlyphXSheet(it)
                }
            }

            GroupDivider()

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
                    .size(24.dp)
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
                Canvas(modifier = Modifier.size(14.dp)) { drawGlyphOnionSkin() }
            }

            Spacer(modifier = Modifier.width(5.dp))

            // 透光台对位快捷开关 (Shift & Trace)
            GlyphButton(
                onClick = { vm.animationToggleShiftTrace() },
                active = vm.anim.shiftTraceActive,
            ) {
                drawGlyphShiftTrace()
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = if (isPortrait) {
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
    }
}

/** 视图分段按钮: 直接落位到目标视图 (不再来回 toggle), 当前视图高亮 */
@Composable
private fun ViewModeButton(
    vm: PaintViewModel,
    mode: TimelineViewMode,
    descRes: Int,
    draw: androidx.compose.ui.graphics.drawscope.DrawScope.(androidx.compose.ui.graphics.Color) -> Unit,
) {
    val active = vm.anim.timelineViewMode == mode
    val label = stringResource(descRes)
    GlyphButton(
        onClick = { vm.anim.timelineViewMode = mode },
        active = active,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        draw(if (active) Morandi.accent else Morandi.text)
    }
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