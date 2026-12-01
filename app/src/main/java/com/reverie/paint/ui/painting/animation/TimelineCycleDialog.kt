/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationRemoveCycle
import com.reverie.paint.core.animationSetCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.ui.theme.Morandi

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

    AlertDialog(
        onDismissRequest = { vm.anim.cycleDialogRange = null },
        title = { Text(stringResource(R.string.anim_cycle_title)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.anim_cycle_range, start + 1, end + 1),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { plays = (plays - 1).coerceAtLeast(2) },
                        enabled = plays > 2,
                    ) { Text("−", fontSize = 18.sp, color = Morandi.text) }
                    Text(
                        text = stringResource(R.string.anim_cycle_plays, plays),
                        color = Morandi.accent,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    TextButton(
                        onClick = { plays = (plays + 1).coerceAtMost(AnimationCycleModel.MAX_PLAYS) },
                        enabled = plays < AnimationCycleModel.MAX_PLAYS,
                    ) { Text("+", fontSize = 18.sp, color = Morandi.text) }
                }
                if (vm.anim.cycles.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.anim_cycle_existing),
                        color = Morandi.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    vm.anim.cycles.forEachIndexed { index, cycle ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                            TextButton(onClick = { vm.animationRemoveCycle(index) }) {
                                Text(stringResource(R.string.anim_cycle_remove), color = Morandi.accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    vm.animationSetCycle(start, end, plays)
                    vm.anim.cycleDialogRange = null
                },
            ) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { vm.anim.cycleDialogRange = null }) {
                Text(stringResource(R.string.cancel))
            }
        },
        containerColor = Morandi.panel,
        titleContentColor = Morandi.text,
        textContentColor = Morandi.subText,
    )
}