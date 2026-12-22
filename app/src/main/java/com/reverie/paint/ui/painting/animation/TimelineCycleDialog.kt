/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationRemoveCycle
import com.reverie.paint.core.animationSetCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

/**
 * 曝光循环段对话框: 对请求区间 [start, end] 设置重复次数 (2..99),
 * 并列出已有循环段供删除。入口: 多选批量栏 / 时间轴菜单。
 */
@Composable
internal fun TimelineCycleDialog(vm: PaintViewModel) {
    val range = vm.anim.cycleDialogRange ?: return
    val start = range.getOrElse(0) { 0 }
    val end = range.getOrElse(1) { start }
    val existingIdx = AnimationCycleModel.cycleAt(vm.anim.cycles, start)
    var plays by remember(range) {
        mutableIntStateOf(vm.anim.cycles.getOrNull(existingIdx)?.plays ?: 2)
    }

    val shape = Theme.cornerShape(16.dp)
    val rowShape = Theme.cornerShape(8.dp)

    Dialog(onDismissRequest = { vm.anim.cycleDialogRange = null }) {
        Column(
            modifier = Modifier
                .width(310.dp)
                .clip(shape)
                .background(Morandi.panel)
                .glassBorder(shape)
                .padding(20.dp),
        ) {
            Text(
                text = stringResource(R.string.anim_cycle_title),
                color = Morandi.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Column(modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.anim_cycle_range, start + 1, end + 1),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PaintingIconButton(
                        icon = R.drawable.ic_minus,
                        description = stringResource(R.string.common_decrease),
                        onClick = { if (plays > 2) plays -= 1 },
                        size = 32.dp,
                        iconSize = 15.dp,
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .clip(rowShape)
                            .background(Morandi.panelHi.copy(alpha = 0.65f))
                            .glassBorder(rowShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.anim_cycle_plays, plays),
                            color = Morandi.accent,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    PaintingIconButton(
                        icon = R.drawable.ic_plus,
                        description = stringResource(R.string.common_increase),
                        onClick = { if (plays < AnimationCycleModel.MAX_PLAYS) plays += 1 },
                        size = 32.dp,
                        iconSize = 15.dp,
                    )
                }
                if (vm.anim.cycles.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.anim_cycle_existing),
                        color = Morandi.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        vm.anim.cycles.forEachIndexed { index, cycle ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(Morandi.panelHi.copy(alpha = 0.55f))
                                    .glassBorder(rowShape)
                                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.anim_cycle_item,
                                        cycle.startFrame + 1,
                                        cycle.endFrame + 1,
                                        cycle.plays,
                                    ),
                                    color = Morandi.text,
                                    fontSize = 13.sp,
                                )
                                PaintingIconButton(
                                    icon = R.drawable.ic_trash,
                                    description = stringResource(R.string.anim_cycle_remove),
                                    onClick = { vm.animationRemoveCycle(index) },
                                    tint = Morandi.error,
                                    size = 26.dp,
                                    iconSize = 14.dp,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                RevoTextButton(onClick = { vm.anim.cycleDialogRange = null }, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        vm.animationSetCycle(start, end, plays)
                        vm.anim.cycleDialogRange = null
                    },
                    primary = true,
                ) {
                    Text(stringResource(R.string.confirm))
                }
            }
        }
    }
}