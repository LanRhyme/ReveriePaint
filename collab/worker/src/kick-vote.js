// SPDX-License-Identifier: GPL-3.0-or-later
import { randomTokenHex } from './common.js';

const COOLDOWN_MS = 10 * 60_000;

// All state lives in the room record so hibernation, reconnects and host changes
// cannot change the electorate or reset the per-initiator cooldown.
export function startVote(meta, peers, initiator, targetId, now, durationMs = 60_000) {
  if (meta.kickVote) return 'vote_active';
  if (peers.length < 3) return 'vote_too_few';
  const target = peers.find((p) => p.peerId === targetId);
  if (!target || targetId === initiator) return 'invalid_kick_target';
  const recent = (meta.voteStarts || []).filter((entry) => entry.at + COOLDOWN_MS > now);
  if (recent.some((entry) => entry.id === initiator)) return 'vote_cooldown';
  meta.voteStarts = [...recent, { id: initiator, at: now }];
  meta.kickVote = {
    id: randomTokenHex(12),
    targetId,
    targetName: target.name,
    deadline: now + durationMs,
    electorate: peers.map((p) => p.peerId),
    yes: [initiator],
    no: [],
  };
}

function eligible(vote, id) {
  return id !== vote.targetId && vote.electorate.includes(id) &&
    !vote.yes.includes(id) && !vote.no.includes(id);
}

export function castVote(vote, peerId, msg, now) {
  if (!vote || vote.id !== msg.voteId || now >= vote.deadline) return 'vote_expired';
  if (!eligible(vote, peerId) || typeof msg.approve !== 'boolean') return 'vote_ineligible';
  (msg.approve ? vote.yes : vote.no).push(peerId);
}

export function votePassed(vote) {
  return vote.yes.length > vote.no.length && 2 * vote.yes.length >= vote.electorate.length;
}

// Never serialize the private state to clients. Remaining time is independent of device clock skew.
export function voteView(vote, peerId, now = Date.now()) {
  if (!vote) return null;
  return {
    voteId: vote.id, targetPeerId: vote.targetId, targetName: vote.targetName,
    remainingMs: Math.max(0, vote.deadline - now), canVote: eligible(vote, peerId),
  };
}
