/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.json.JSONObject

/** Only the Worker knows the electorate and the ballots. Device time is monotonic. */
data class CollabKickVote(
    val id: String,
    val targetPeerId: String,
    val targetName: String,
    val deadlineMs: Long,
    val canVote: Boolean,
) {
    fun secondsLeft(nowMs: Long): Int = ((deadlineMs - nowMs).coerceIn(0L, 60_000L) + 999L).toInt() / 1000

    companion object {
        fun parse(json: JSONObject?, nowMs: Long): CollabKickVote? {
            if (json == null) return null
            val id = json.optString("voteId")
            val target = json.optString("targetPeerId")
            if (id.isBlank() || target.isBlank()) return null
            return CollabKickVote(
                id, target, json.optString("targetName").ifBlank { target },
                nowMs + json.optLong("remainingMs").coerceIn(0L, 60_000L),
                json.optBoolean("canVote", false),
            )
        }

        fun canStart(peers: List<CollabPeer>, self: String, target: String): Boolean =
            self != target && peers.any { it.peerId == self && it.signalingOnline } &&
                peers.any { it.peerId == target && it.signalingOnline } && peers.count { it.signalingOnline } >= 3
    }
}
