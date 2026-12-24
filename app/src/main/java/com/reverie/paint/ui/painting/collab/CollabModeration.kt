/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.ui.painting.collab

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.canStartKickVote
import com.reverie.paint.core.castKickVote
import com.reverie.paint.core.startKickVote
import com.reverie.paint.model.CollabKickVote
import com.reverie.paint.model.CollabPeer
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

@Composable
internal fun CollabMemberActions(
    vm: PaintViewModel,
    peer: CollabPeer,
    onHandoff: () -> Unit,
    onKick: () -> Unit,
) {
    val canStart = vm.canStartKickVote(peer.peerId)
    if (!canStart && !vm.collab.canManageRoom) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (canStart) {
            RevoTextButton(onClick = { vm.startKickVote(peer.peerId) }) {
                Text(stringResource(R.string.collab_vote_start), fontSize = 11.sp)
            }
        }
        if (vm.collab.canManageRoom) {
            if (peer.signalingOnline) {
                RevoTextButton(onClick = onHandoff) {
                    Text(stringResource(R.string.collab_handoff_short), fontSize = 11.sp)
                }
            }
            RevoTextButton(onClick = onKick, contentColor = Theme.current.error) {
                Text(stringResource(R.string.collab_kick), fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun CollabVoteBar(vm: PaintViewModel, vote: CollabKickVote) {
    val colors = Theme.current
    val shape = RoundedCornerShape(50)
    var seconds by remember(vote) {
        mutableIntStateOf(vote.secondsLeft(SystemClock.elapsedRealtime()))
    }
    LaunchedEffect(vote) {
        while (seconds > 0) {
            val remaining = vote.deadlineMs - SystemClock.elapsedRealtime()
            delay((remaining - (seconds - 1) * 1000L).coerceIn(1L, 1000L))
            seconds = vote.secondsLeft(SystemClock.elapsedRealtime())
        }
    }
    if (seconds <= 0) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.panel.copy(alpha = 0.96f))
            .glassBorder(shape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.collab_vote_prompt, vote.targetName),
            modifier = Modifier.weight(1f),
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 12.sp,
        )
        Text(stringResource(R.string.collab_vote_seconds, seconds), fontSize = 11.sp, color = colors.subText)
        if (vote.canVote) {
            RevoTextButton(onClick = { vm.castKickVote(vote.id, true) }, contentColor = colors.error) {
                Text(stringResource(R.string.collab_vote_yes), fontSize = 11.sp)
            }
            RevoTextButton(onClick = { vm.castKickVote(vote.id, false) }, contentColor = colors.accent) {
                Text(stringResource(R.string.collab_vote_no), fontSize = 11.sp)
            }
        }
    }
}
