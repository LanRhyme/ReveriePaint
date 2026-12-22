/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import com.reverie.paint.core.animationTogglePlay
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationBatchAdjustExposure
import com.reverie.paint.core.animationBatchDeleteSelected
import com.reverie.paint.core.animationBatchDuplicateSelected
import com.reverie.paint.core.animationBatchShiftSelected
import com.reverie.paint.core.animationClearSelectedFrames
import com.reverie.paint.core.animationFramesToLayers
import com.reverie.paint.core.animationInvertSelectedFrames
import com.reverie.paint.core.animationSelectAllFrames
import com.reverie.paint.core.animationSetSelectedDuration
import com.reverie.paint.core.selectedTrackIndex
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import androidx.compose.ui.res.pluralStringResource

/**
 * 时间轴多选模式下的底部批量操作栏。
 *
 * 替代常态控制条展示, 提供:
 * 退出多选 / 选中帧数计数 / 一拍N (1/2/3) / 批量曝光伸缩 (+1/-1) / 左右平移 / 批量复制 / 批量删除 / 全选 / 反选 / 清空。
 */
@Composable
internal fun TimelineBatchBar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
) {
    val selectedCount = vm.anim.selectedFrames.size
    val track = vm.selectedTrackIndex()
    val scrollState = rememberScrollState()

    val isFloating = !vm.studioQuickActive && vm.floatingUiConfig.enabled

    Row(
        modifier = modifier
            .padding(horizontal = if (isFloating) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 固定左: 退出多选 + 播放 (多选态下播放不消失)
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_exit),
            onClick = {
                vm.anim.isMultiSelectMode = false
                vm.animationClearSelectedFrames()
            },
            draw = { drawGlyphClose() },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphButton(onClick = { vm.animationTogglePlay() }) {
            if (vm.anim.isPlaying) drawGlyphPause() else drawGlyphPlay()
        }
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(18.dp)
                .background(Morandi.border.copy(alpha = 0.5f)),
        )
        Spacer(modifier = Modifier.width(6.dp))

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
        ) {

        // 选中帧数徽标
        Box(
            modifier = Modifier
                .height(26.dp)
                .clip(Theme.cornerShape(6.dp))
                .background(Morandi.accent.copy(alpha = 0.20f))
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = selectedCount,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn())
                        .togetherWith(slideOutVertically { -it / 2 } + fadeOut())
                },
                label = "batchCountAnim",
            ) { count ->
                Text(
                    text = pluralStringResource(R.plurals.anim_batch_selected_count, count, count),
                    color = Morandi.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // 一拍 N 快捷操作
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_hold_1),
            onClick = { vm.animationSetSelectedDuration(track, 1) },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_hold_2),
            onClick = { vm.animationSetSelectedDuration(track, 2) },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_hold_3),
            onClick = { vm.animationSetSelectedDuration(track, 3) },
        )

        Spacer(modifier = Modifier.width(6.dp))

        // 批量曝光伸缩
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_plus_1),
            onClick = { vm.animationBatchAdjustExposure(track, 1) },
            draw = { drawGlyphPlus() },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_minus_1),
            onClick = { vm.animationBatchAdjustExposure(track, -1) },
            draw = { drawGlyphMinus() },
        )

        Spacer(modifier = Modifier.width(10.dp))

        // 左右平移
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_shift_left),
            onClick = { vm.animationBatchShiftSelected(track, -1) },
            draw = { drawGlyphShiftLeft() },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_shift_right),
            onClick = { vm.animationBatchShiftSelected(track, 1) },
            draw = { drawGlyphShiftRight() },
        )

        Spacer(modifier = Modifier.width(10.dp))

        // 「帧转图层」: 拆的是**当前选中的那些帧**, 源就是当前轨道。
        // 运行时换成"拆分中"占位防重复触发; 详细进度见 FramesToLayersProgressOverlay
        // (浮层挂在时间轴面板上, 两个入口都能看到 —— 只做在这里的话, 从菜单启动就看不到)。
        if (vm.anim.framesToLayersTotal > 0) {
            GlyphTextButton(
                text = stringResource(R.string.f2l_running),
                onClick = {},
            )
        } else {
            GlyphTextButton(
                text = stringResource(R.string.f2l_menu),
                onClick = { vm.animationFramesToLayers(track, vm.anim.selectedFrames.toList()) },
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        // 批量复制
        GlyphTextButton(
            text = stringResource(R.string.anim_duplicate_frame),
            onClick = { vm.animationBatchDuplicateSelected(track) },
            draw = { drawGlyphDuplicate() },
        )

        Spacer(modifier = Modifier.width(4.dp))

        // 批量删除
        GlyphTextButton(
            text = stringResource(R.string.anim_delete_frame),
            onClick = { vm.animationBatchDeleteSelected(track) },
            draw = { drawGlyphTrash() },
        )

        Spacer(modifier = Modifier.width(4.dp))

        // 曝光循环段: 选中帧区间重复曝光 N 次 (TVPaint cycle 语义)
        GlyphTextButton(
            text = stringResource(R.string.anim_cycle_menu),
            onClick = {
                val sel = vm.anim.selectedFrames
                if (sel.isNotEmpty()) {
                    vm.anim.cycleDialogRange = intArrayOf(sel.min(), sel.max())
                }
            },
            draw = { drawGlyphCycle() },
        )

        Spacer(modifier = Modifier.width(12.dp))

        // 全选 / 反选 / 清空
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_select_all),
            onClick = { vm.animationSelectAllFrames(track) },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_invert_selection),
            onClick = { vm.animationInvertSelectedFrames(track) },
        )
        Spacer(modifier = Modifier.width(4.dp))
        GlyphTextButton(
            text = stringResource(R.string.anim_batch_clear_selection),
            onClick = { vm.animationClearSelectedFrames() },
        )
        }
    }
}
