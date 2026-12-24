/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.core

import android.os.SystemClock
import com.reverie.paint.R
import com.reverie.paint.model.CollabConnectionPhase
import com.reverie.paint.model.CollabKickVote

internal fun PaintViewModel.canStartKickVote(target: String): Boolean =
    collab.isActive && collab.kickVotingSupported && collab.kickVote == null &&
        collab.phase == CollabConnectionPhase.CONNECTED &&
        CollabKickVote.canStart(collab.peers, collab.selfPeerId, target)

internal fun PaintViewModel.startKickVote(target: String) {
    if (!canStartKickVote(target)) {
        showActionToast(R.string.collab_vote_unavailable, R.drawable.ic_cloud)
        return
    }
    if (collab.signalingClient?.startKickVote(target) != true) {
        showActionToast(R.string.collab_err_network, R.drawable.ic_cloud)
    }
}

internal fun PaintViewModel.castKickVote(voteId: String, approve: Boolean) {
    val vote = collab.kickVote ?: return
    if (!vote.canVote || vote.id != voteId || vote.secondsLeft(SystemClock.elapsedRealtime()) == 0) return
    if (collab.signalingClient?.castKickVote(voteId, approve) == true) {
        collab.kickVote = vote.copy(canVote = false)
    } else {
        showActionToast(R.string.collab_err_network, R.drawable.ic_cloud)
    }
}

internal fun PaintViewModel.applyCollabModeration() {
    val gen = collab.sessionGeneration
    val voting = collab.kickVote != null
    val removed = collab.removedPeerIds.joinToString(",")
    runCore(render = false) {
        if (collab.sessionGeneration != gen || !collab.nativeStarted) return@runCore
        if (!ReverieCoreBridge.collabApplyModeration(voting, removed)) {
            mainHandler.post {
                if (collab.sessionGeneration == gen) {
                    showActionToast(R.string.collab_vote_unavailable, R.drawable.ic_cloud)
                }
            }
        }
    }
}
