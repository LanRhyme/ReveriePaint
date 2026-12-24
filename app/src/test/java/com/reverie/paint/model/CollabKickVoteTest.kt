/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollabKickVoteTest {
    private val host = CollabPeer("host", "Host", CollabRole.HOST, joinedAt = 10)
    private val a = CollabPeer("peer_a", "A", CollabRole.PEER, joinedAt = 20)
    private val b = CollabPeer("peer_b", "B", CollabRole.PEER, joinedAt = 30)

    @Test
    fun `only three or more online members may initiate against another online member including host`() {
        val all = listOf(host, a, b)
        assertTrue(CollabKickVote.canStart(all, a.peerId, host.peerId))
        assertTrue(CollabKickVote.canStart(all, host.peerId, b.peerId))
        assertFalse(CollabKickVote.canStart(all, a.peerId, a.peerId))
        assertFalse(CollabKickVote.canStart(all, a.peerId, "unknown"))
        val offline = a.copy(signalingOnline = false, connectedP2P = true)
        assertFalse(CollabKickVote.canStart(listOf(host, offline, b), b.peerId, host.peerId))
        assertEquals(b, CollabTopologyPolicy.electNextHost(listOf(host, offline, b), host.peerId))
    }

    @Test
    fun `countdown uses remaining time on reconnect and never grants a second ballot locally`() {
        val json = JSONObject().put("voteId", "v1").put("targetPeerId", "host")
            .put("remainingMs", 1501L).put("canVote", false)
        val vote = checkNotNull(CollabKickVote.parse(json, 1_000_000L))
        assertFalse(vote.canVote)
        assertEquals(2, vote.secondsLeft(1_000_000L))
        assertEquals(1, vote.secondsLeft(1_000_501L))
        assertEquals(0, vote.secondsLeft(1_001_501L))
        assertEquals(0, vote.secondsLeft(2_000_000L))
        assertNull(CollabKickVote.parse(JSONObject(), 100L))
        assertNull(CollabKickVote.parse(null, 100L))
    }
}
