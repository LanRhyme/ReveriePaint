// SPDX-License-Identifier: GPL-3.0-or-later

import { castVote, startVote, votePassed, voteView } from './kick-vote.js';
import { DurableObject } from 'cloudflare:workers';
import {
  DEFAULT_MAX_PEERS,
  HttpError,
  MAX_ROOM_CONNECTIONS,
  MAX_SIGNAL_BYTES,
  PEER_ID_RE,
  buildIceServers,
  deriveMeshPort,
  deriveMeshSubnetByte,
  jsonResponse,
  parsePositiveInt,
  parseRelayMeta,
  parseRelayPeers,
  parseStunServers,
  parseStunV6Servers,
  randomTokenHex,
  sanitizeName,
  sanitizeSavePolicy,
  sanitizeTitle,
  sha256Hex,
  timingSafeEqualStr,
} from './common.js';

const HOST_ACTIONS = new Set(['kick', 'approve', 'reject', 'handoff_host', 'update_room', 'close_room']);
const STORAGE_ROOM_KEY = 'room_meta';
const HOST_CLAIM_GRACE_MS = 5000;
// Existing clients try claim_host at 5.6 s. If their first candidate has no
// canvas, let the room alarm pick a synchronized successor once instead.
const HOST_FALLBACK_MS = 7000;
// 房主断线后的重新认领窗口: 窗口内凭 peerId 即可换发新 hostToken,
// 覆盖"客户端进程被杀/交接消息丢失导致本地没有 token"的场景, 窗口外仍需正确 token
const HOST_RECLAIM_WINDOW_MS = 60000;
// 异常掉线(未发 leave) 的成员超过该时长后惰性清理昵称占位与虚拟 IP 占用 (默认 30 分钟)
const DEFAULT_GHOST_PEER_TTL_MS = 30 * 60_000;
// 房间存活上限: 有活跃连接时按活动顺延, 最多 7 天
const MAX_ROOM_TTL_MS = 7 * 86400000;

// Same tie-break as CollabTopologyPolicy.electNextHost.
function compareJoinOrder(a, b) {
  return a.joinedAt - b.joinedAt || (a.peerId < b.peerId ? -1 : a.peerId > b.peerId ? 1 : 0);
}

// Preflight lets older Android clients exit the join UI. Check the actual upgrade
// too, including reconnects that skip /info, before replacing any existing socket.
function checkCanvasSupport(meta, url) {
  if (meta.canvasMeta?.infiniteCanvas === true && url.searchParams.get('infiniteCanvas') !== '1') {
    throw new HttpError(409, 'infinite_canvas_requires_update', 'Update ReveriePaint to join an infinite canvas');
  }
}

export class CollabRoom extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    // Hibernation 下由边缘直接响应文本 "ping" -> "pong", 零计算耗时与请求配额消耗
    this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
    // 大厅目录写入指纹 (实例内存态): 内容未变化时跳过 DELETE + INSERT
    this.directoryFingerprint = '';
  }

  async fetch(request) {
    // Joining involves password hashing and directory I/O. Don't persist a stale
    // room over ballots or a ban while waiting on those operations.
    if (new URL(request.url).pathname === '/ws') {
      return this.ctx.blockConcurrencyWhile(() => this.route(request));
    }
    return this.route(request);
  }

  async route(request) {
    const url = new URL(request.url);
    try {
      if (url.pathname === '/init' && request.method === 'POST') {
        return await this.handleInit(request);
      }
      if (url.pathname === '/info' && request.method === 'GET') {
        return await this.handleInfo(url);
      }
      if (url.pathname === '/ws' && request.method === 'GET') {
        return await this.handleWebSocket(request, url);
      }
      return jsonResponse({ ok: false, error: 'not_found' }, 404);
    } catch (err) {
      if (err instanceof HttpError) {
        return jsonResponse({ ok: false, error: err.code, message: err.message }, err.status);
      }
      return jsonResponse({ ok: false, error: 'internal' }, 500);
    }
  }

  async handleInit(request) {
    const body = await request.json().catch(() => null);
    if (!body || typeof body !== 'object') {
      throw new HttpError(400, 'bad_json', 'invalid JSON body');
    }

    const roomCode = String(body.roomCode || '');
    const hostPeerId = String(body.hostPeerId || '');
    if (!PEER_ID_RE.test(hostPeerId)) {
      throw new HttpError(400, 'invalid_peer_id', 'invalid hostPeerId');
    }

    const now = Date.now();
    const existing = await this.ctx.storage.get(STORAGE_ROOM_KEY);
    if (existing && now < existing.expiresAt && this.ctx.getWebSockets().length > 0) {
      throw new HttpError(409, 'room_exists', 'room code already active');
    }

    // 下限 5s 仅为本地联调与自动化测试用短 TTL, 生产默认 24h
    const roomTtlMs = parsePositiveInt(this.env.ROOM_TTL_MS, 86400000, 5000, MAX_ROOM_TTL_MS);
    const idleTtlMs = parsePositiveInt(this.env.IDLE_TTL_MS, 1800000, 60000, roomTtlMs);
    const maxPeers = parsePositiveInt(body.maxPeers, DEFAULT_MAX_PEERS, 2, MAX_ROOM_CONNECTIONS);
    const requireApproval = Boolean(body.requireApproval);
    const isPublic = Boolean(body.isPublic);
    const title = sanitizeTitle(body.title);
    if (isPublic && !title) {
      throw new HttpError(400, 'room_title_required', 'public room requires a title');
    }
    const savePolicy = sanitizeSavePolicy(body.savePolicy);
    const password = typeof body.password === 'string' ? body.password : '';
    const passwordHash = password.length > 0 ? await sha256Hex(password) : '';
    const hostToken = randomTokenHex(24);
    const hostPeerToken = randomTokenHex(16);
    const hostName = sanitizeName(body.hostName, 'Host');
    const canvasMeta = body.canvasMeta && typeof body.canvasMeta === 'object' ? body.canvasMeta : null;
    if (canvasMeta?.infiniteCanvas !== undefined && typeof canvasMeta.infiniteCanvas !== 'boolean') {
      throw new HttpError(400, 'invalid_canvas_meta', 'canvasMeta.infiniteCanvas must be a boolean');
    }
    const meshSubnetByte = deriveMeshSubnetByte(roomCode);
    const meshPort = deriveMeshPort(roomCode);
    const meshSecret = randomTokenHex(12);
    const hostVirtualIp = `10.144.${meshSubnetByte}.10`;

    const meta = {
      roomCode,
      hostPeerId,
      hostName,
      hostToken,
      passwordHash,
      requireApproval,
      maxPeers,
      isPublic,
      title,
      savePolicy,
      canvasMeta,
      meshNetwork: `rvp-${roomCode}`,
      meshSecret,
      meshSubnetByte,
      meshPort,
      nextIpOctet: 11,
      admittedPeers: {
        [hostPeerId]: {
          name: hostName,
          joinedAt: now,
          disconnectedAt: 0,
          virtualIp: hostVirtualIp,
          token: hostPeerToken,
        },
      },
      knownPeers: {
        [hostPeerId]: {
          name: hostName,
          joinedAt: now,
          virtualIp: hostVirtualIp,
          token: hostPeerToken,
        },
      },
      kickedPeers: [],
      createdAt: now,
      lastActiveAt: now,
      expiresAt: now + roomTtlMs,
      hostDisconnectedAt: 0,
      pendingHostAuthPeerId: '',
    };

    await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    await this.ctx.storage.setAlarm(now + idleTtlMs);
    this.directoryFingerprint = '';
    if (isPublic) {
      await this.syncDirectory(meta, {
        peerCountOverride: 1,
        expiresAtOverride: Math.min(meta.expiresAt, now + 60_000),
      });
    } else if (existing?.isPublic) {
      await this.syncDirectory({ roomCode }, { forceRemove: true });
    }

    const iceServers = await buildIceServers(this.env, hostPeerId);
    const easyTier = this.buildEasyTierPayload(meta, hostPeerId);
    return jsonResponse({
      ok: true,
      roomCode,
      hostPeerId,
      hostToken,
      requireApproval,
      hasPassword: passwordHash.length > 0,
      maxPeers,
      isPublic,
      title: meta.title,
      savePolicy,
      expiresInMs: roomTtlMs,
      iceServers,
      easyTier,
    });
  }

  async handleInfo(url) {
    const meta = await this.loadActiveRoom();
    if (!meta) {
      throw new HttpError(404, 'room_not_found', 'room not found or expired');
    }
    checkCanvasSupport(meta, url);
    const peers = this.listAdmittedPeers();
    return jsonResponse({
      ok: true,
      roomCode: meta.roomCode,
      hostPeerId: meta.hostPeerId,
      hostName: meta.hostName,
      requireApproval: meta.requireApproval,
      hasPassword: meta.passwordHash.length > 0,
      maxPeers: meta.maxPeers,
      isPublic: Boolean(meta.isPublic),
      title: meta.title || '',
      savePolicy: sanitizeSavePolicy(meta.savePolicy),
      peerCount: peers.length,
      peerNames: peers.map((p) => p.name),
      peers: peers.map((p) => ({ peerId: p.peerId, name: p.name })),
      canvasMeta: meta.canvasMeta,
      expiresAt: meta.expiresAt,
    });
  }

  async handleWebSocket(request, url) {
    if ((request.headers.get('upgrade') || '').toLowerCase() !== 'websocket') {
      throw new HttpError(426, 'upgrade_required', 'expected WebSocket upgrade');
    }

    const meta = await this.loadActiveRoom();
    if (!meta) {
      throw new HttpError(404, 'room_not_found', 'room not found or expired');
    }
    checkCanvasSupport(meta, url);
    await this.settleVoteIfDue(meta);
    if (!meta.hostPeerId) throw new HttpError(404, 'room_not_found', 'room closed');
    this.pruneGhostPeers(meta);

    const peerId = String(url.searchParams.get('peerId') || '');
    if (!PEER_ID_RE.test(peerId)) {
      throw new HttpError(400, 'invalid_peer_id', 'invalid peerId');
    }

    if (meta.kickedPeers?.includes(peerId)) {
      throw new HttpError(403, 'kicked', 'removed from room');
    }
    const roleParam = url.searchParams.get('role') || 'peer';
    if (roleParam !== 'host' && roleParam !== 'peer') {
      throw new HttpError(400, 'invalid_role', 'role must be host or peer');
    }

    const token = String(url.searchParams.get('token') || '');
    const providedPeerToken = String(url.searchParams.get('pt') || '');
    const now = Date.now();
    // 房主退房时若接任者恰好离线, 服务端先记账; 该成员以 peer 身份重连时直接补发房主凭据
    const pendingHostAuth = roleParam !== 'host' && meta.pendingHostAuthPeerId === peerId;
    const isHost = roleParam === 'host';
    // 房主本地丢了 hostToken (进程被杀/状态重置/交接消息丢失) 时, 断线窗口内可凭 peerId 重新认领
    const reclaimWindowMs = parsePositiveInt(
      this.env.HOST_RECLAIM_WINDOW_MS,
      HOST_RECLAIM_WINDOW_MS,
      1000,
      7 * 86400000,
    );
    const reclaimHost = !isHost && !pendingHostAuth && peerId === meta.hostPeerId &&
      !this.findSocketByPeerId(peerId) &&
      now - (Number(meta.hostDisconnectedAt) || Number(meta.createdAt) || now) <= reclaimWindowMs;
    if (isHost) {
      if (peerId !== meta.hostPeerId || !timingSafeEqualStr(token, meta.hostToken)) {
        throw new HttpError(403, 'invalid_host_token', 'host authentication failed');
      }
    } else if (peerId === meta.hostPeerId && !pendingHostAuth && !reclaimHost) {
      throw new HttpError(409, 'peer_id_conflict', 'peerId conflicts with host');
    }
    const becomesHost = isHost || pendingHostAuth || reclaimHost;
    const readyParam = url.searchParams.get('canvasReady');
    const canvasReady = readyParam === '1' ? true : readyParam === '0' ? false : undefined;
    if (becomesHost && canvasReady === false) {
      throw new HttpError(409, 'host_canvas_not_ready', 'cannot host without a canvas');
    }

    const existingForPeer = this.ctx.getWebSockets(peerId);
    const activeSockets = this.ctx.getWebSockets();
    if (existingForPeer.length === 0 && activeSockets.length >= MAX_ROOM_CONNECTIONS) {
      throw new HttpError(429, 'room_full', 'room connection limit reached');
    }

    const admittedPeers = this.listAdmittedPeers();
    const prevAdmitted = meta.admittedPeers && meta.admittedPeers[peerId];
    const knownRecord = meta.knownPeers && meta.knownPeers[peerId];
    const savedPeerToken = prevAdmitted?.token || knownRecord?.token || '';
    const hasValidPeerToken = Boolean(savedPeerToken) && timingSafeEqualStr(providedPeerToken, savedPeerToken);

    if (!becomesHost && !hasValidPeerToken && meta.passwordHash.length > 0) {
      const providedPw = String(url.searchParams.get('pw') || '');
      const providedHash = providedPw.length > 0 ? await sha256Hex(providedPw) : '';
      if (!timingSafeEqualStr(providedHash, meta.passwordHash)) {
        throw new HttpError(403, 'invalid_password', 'wrong room password');
      }
    }

    const alreadyAdmitted = Boolean(prevAdmitted) ||
      hasValidPeerToken ||
      existingForPeer.some((s) => s.deserializeAttachment()?.status === 'admitted');
    if (!becomesHost && !alreadyAdmitted && admittedPeers.length >= meta.maxPeers) {
      throw new HttpError(409, 'room_full', 'room reached maxPeers');
    }

    const name = sanitizeName(url.searchParams.get('name'), becomesHost ? meta.hostName : 'Artist');
    if (!becomesHost && this.isNicknameTaken(meta, name, peerId)) {
      throw new HttpError(409, 'duplicate_name', 'nickname already taken in room');
    }

    // 若同 peerId 重连, 标记旧连接为 replaced 避免延迟 close 误发断线广播
    for (const oldWs of existingForPeer) {
      const att = oldWs.deserializeAttachment() || {};
      oldWs.serializeAttachment({ ...att, replaced: true });
      try {
        oldWs.close(4001, 'replaced');
      } catch {}
    }

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    const status = becomesHost || !meta.requireApproval || alreadyAdmitted ? 'admitted' : 'pending';
    const joinedAt = prevAdmitted?.joinedAt || knownRecord?.joinedAt || now;

    this.ctx.acceptWebSocket(server, [peerId]);
    server.serializeAttachment({
      peerId,
      role: becomesHost ? 'host' : 'peer',
      name,
      status,
      joinedAt,
      canvasReady,
      replaced: false,
    });

    meta.lastActiveAt = now;
    if (!meta.admittedPeers || typeof meta.admittedPeers !== 'object') {
      meta.admittedPeers = {};
    }
    if (!meta.knownPeers || typeof meta.knownPeers !== 'object') {
      meta.knownPeers = {};
    }
    let peerVirtualIp = '';
    let issuedPeerToken = savedPeerToken || randomTokenHex(16);
    if (status === 'admitted') {
      peerVirtualIp = this.ensurePeerVirtualIp(meta, peerId);
      meta.admittedPeers[peerId] = {
        name,
        joinedAt,
        disconnectedAt: 0,
        virtualIp: peerVirtualIp,
        token: issuedPeerToken,
      };
      meta.knownPeers[peerId] = {
        name,
        joinedAt,
        virtualIp: peerVirtualIp,
        token: issuedPeerToken,
      };
    }
    if (becomesHost) {
      meta.hostDisconnectedAt = 0;
      meta.pendingHostAuthPeerId = '';
      meta.hostName = name;
      // 重新认领时换发新 token: 旧 token 即使泄漏也立即失效
      if (reclaimHost) meta.hostToken = randomTokenHex(24);
    }
    this.extendRoomTtl(meta, now);
    await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    await this.scheduleIdleAlarm(meta);
    if (status === 'admitted' && meta.isPublic) {
      await this.syncDirectory(meta);
    }

    const iceServers = await buildIceServers(this.env, peerId);
    const roomInfoPayload = {
      isPublic: Boolean(meta.isPublic),
      title: meta.title || '',
      hasPassword: Boolean(meta.passwordHash),
      requireApproval: Boolean(meta.requireApproval),
      maxPeers: meta.maxPeers,
      savePolicy: sanitizeSavePolicy(meta.savePolicy),
    };
    if (status === 'admitted') {
      const currentAdmitted = this.listAdmittedPeers(null, meta);
      this.sendJson(server, {
        type: 'welcome',
        roomCode: meta.roomCode,
        selfPeerId: peerId,
        hostPeerId: meta.hostPeerId,
        status: 'admitted',
        peerToken: issuedPeerToken,
        iceServers,
        easyTier: this.buildEasyTierPayload(meta, peerId),
        peers: currentAdmitted,
        canvasReady,
        canvasMeta: meta.canvasMeta,
        ...roomInfoPayload,
        ...this.moderationState(meta, peerId),
      });

      if (pendingHostAuth || reclaimHost) {
        // 离线交接的接任者上线, 或原房主断线后重新认领: 补发房主凭据并通知其余成员
        this.sendJson(server, {
          type: 'host_promoted',
          hostPeerId: peerId,
          hostToken: meta.hostToken,
          hostVirtualIp: peerVirtualIp,
        });
        this.broadcastAdmitted(
          {
            type: 'host_changed',
            hostPeerId: peerId,
            hostName: name,
            hostVirtualIp: peerVirtualIp,
          },
          peerId,
        );
      }

      if (!becomesHost) {
        // Reconnecting clients missed the original disconnect. Without this event a
        // deferred handoff can stall forever if the first candidate never comes back.
        if (meta.hostDisconnectedAt > 0) {
          this.sendJson(server, { type: 'host_offline', hostPeerId: meta.hostPeerId });
        }
        this.broadcastAdmitted(
          { type: 'peer_joined', peer: { peerId, role: 'peer', name, joinedAt, virtualIp: peerVirtualIp } },
          peerId,
        );
      } else {
        // 房主上线/重连时把待审批列表与在线成员状态推给房主
        this.broadcastAdmitted({
          type: 'host_online', hostPeerId: peerId,
          peer: { peerId, role: 'host', name, joinedAt, virtualIp: peerVirtualIp },
        }, peerId);
        this.sendPendingRequests(server);
      }
    } else {
      this.sendJson(server, {
        type: 'welcome',
        roomCode: meta.roomCode,
        selfPeerId: peerId,
        hostPeerId: meta.hostPeerId,
        status: 'pending',
        iceServers,
      });
      const host = this.findAdmittedSocket(meta.hostPeerId);
      if (host) this.sendJoinRequest(host, { peerId, name, joinedAt });
    }

    return new Response(null, { status: 101, webSocket: client });
  }

  async webSocketMessage(ws, message) {
    if (typeof message !== 'string') {
      this.sendJson(ws, { type: 'error', code: 'text_only' });
      return;
    }
    if (new TextEncoder().encode(message).byteLength > MAX_SIGNAL_BYTES) {
      this.sendJson(ws, { type: 'error', code: 'payload_too_large' });
      return;
    }

    let msg;
    try {
      msg = JSON.parse(message);
    } catch {
      this.sendJson(ws, { type: 'error', code: 'bad_json' });
      return;
    }
    if (!msg || typeof msg !== 'object' || typeof msg.type !== 'string') {
      this.sendJson(ws, { type: 'error', code: 'bad_message' });
      return;
    }

    if (msg.type === 'signal') return this.handleRoomMessage(ws, msg);
    return this.ctx.blockConcurrencyWhile(() => this.handleRoomMessage(ws, msg));
  }

  async handleRoomMessage(ws, msg) {
    const sender = ws.deserializeAttachment();
    if (sender?.replaced) return;
    if (!sender || !sender.peerId) {
      ws.close(4002, 'missing_session');
      return;
    }

    const meta = await this.loadActiveRoom();
    if (!meta) {
      this.sendJson(ws, { type: 'room_closed', reason: 'expired' });
      ws.close(4004, 'expired');
      return;
    }

    if (msg.type !== 'signal') await this.settleVoteIfDue(meta);
    if (!meta.hostPeerId || meta.kickedPeers?.includes(sender.peerId)) return;
    if (meta.kickVote && HOST_ACTIONS.has(msg.type)) {
      this.sendJson(ws, { type: 'error', code: 'vote_active' });
      // A host can have dismissed this request just before receiving the vote notice.
      if (sender.peerId === meta.hostPeerId && (msg.type === 'approve' || msg.type === 'reject')) {
        const id = typeof msg.targetPeerId === 'string' ? msg.targetPeerId : '';
        const pending = this.findSocketByPeerId(id)?.deserializeAttachment();
        if (pending?.status === 'pending') this.sendJoinRequest(ws, pending);
      }
      return;
    }
    switch (msg.type) {
      case 'canvas_ready': {
        if (sender.status !== 'admitted' || typeof msg.ready !== 'boolean' || sender.canvasReady === undefined) {
          this.sendJson(ws, { type: 'error', code: 'bad_message' });
          return;
        }
        if (sender.canvasReady === msg.ready) return;
        // Readiness belongs to this socket, never to a persisted peer ID. A cold
        // restart must not inherit the previous process's loaded canvas.
        ws.serializeAttachment({ ...sender, canvasReady: msg.ready });
        if (meta.hostDisconnectedAt) await this.scheduleIdleAlarm(meta);
        return;
      }

      case 'start_kick_vote':
      case 'cast_kick_vote': {
        if (sender.status !== 'admitted' || !this.findAdmittedSocket(sender.peerId)) {
          this.sendJson(ws, { type: 'error', code: 'not_admitted' });
          return;
        }
        const now = Date.now();
        const starting = msg.type === 'start_kick_vote';
        const error = starting
          ? startVote(meta, this.listAdmittedPeers(), sender.peerId, msg.targetPeerId, now,
              parsePositiveInt(this.env.KICK_VOTE_MS, 60_000, 1000, 60_000))
          : castVote(meta.kickVote, sender.peerId, msg, now);
        if (error) {
          this.sendJson(ws, { type: 'error', code: error });
          return;
        }
        meta.lastActiveAt = now;
        this.extendRoomTtl(meta, now);
        await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
        if (starting) {
          await this.scheduleIdleAlarm(meta);
          for (const sock of this.ctx.getWebSockets()) {
            const att = sock.deserializeAttachment();
            if (att?.status !== 'admitted' || att.replaced) continue;
            this.sendJson(sock, { type: 'kick_vote_started', ...voteView(meta.kickVote, att.peerId) });
          }
        }
        return;
      }

      case 'signal': {
        if (sender.status !== 'admitted') {
          this.sendJson(ws, { type: 'error', code: 'not_admitted' });
          return;
        }
        const to = typeof msg.to === 'string' ? msg.to : '';
        if (!to || to === sender.peerId || msg.payload === undefined) {
          this.sendJson(ws, { type: 'error', code: 'invalid_signal_target' });
          return;
        }
        if (to === '*') {
          this.broadcastAdmitted(
            {
              type: 'signal',
              from: sender.peerId,
              payload: msg.payload,
            },
            sender.peerId,
          );
          break;
        }
        const delivered = this.sendToAdmittedPeer(to, {
          type: 'signal',
          from: sender.peerId,
          payload: msg.payload,
        });
        if (!delivered) {
          this.sendJson(ws, { type: 'signal_undelivered', to });
        }
        break;
      }

      case 'approve':
      case 'reject': {
        if (sender.peerId !== meta.hostPeerId) {
          this.sendJson(ws, { type: 'error', code: 'host_only' });
          return;
        }
        const targetId = typeof msg.targetPeerId === 'string' ? msg.targetPeerId : '';
        const targetWs = this.findSocketByPeerId(targetId);
        if (!targetWs) return;
        const targetAtt = targetWs.deserializeAttachment();
        if (!targetAtt || targetAtt.status !== 'pending') return;

        if (msg.type === 'approve') {
          targetWs.serializeAttachment({ ...targetAtt, status: 'admitted' });
          if (!meta.admittedPeers || typeof meta.admittedPeers !== 'object') {
            meta.admittedPeers = {};
          }
          if (!meta.knownPeers || typeof meta.knownPeers !== 'object') {
            meta.knownPeers = {};
          }
          const targetVirtualIp = this.ensurePeerVirtualIp(meta, targetAtt.peerId);
          const issuedPeerToken =
            meta.knownPeers[targetAtt.peerId]?.token || randomTokenHex(16);
          meta.admittedPeers[targetAtt.peerId] = {
            name: targetAtt.name,
            joinedAt: targetAtt.joinedAt,
            disconnectedAt: 0,
            virtualIp: targetVirtualIp,
            token: issuedPeerToken,
          };
          meta.knownPeers[targetAtt.peerId] = {
            name: targetAtt.name,
            joinedAt: targetAtt.joinedAt,
            virtualIp: targetVirtualIp,
            token: issuedPeerToken,
          };
          const iceServers = await buildIceServers(this.env, targetAtt.peerId);
          this.sendJson(targetWs, {
            type: 'admitted',
            roomCode: meta.roomCode,
            selfPeerId: targetAtt.peerId,
            hostPeerId: meta.hostPeerId,
            peerToken: issuedPeerToken,
            iceServers,
            easyTier: this.buildEasyTierPayload(meta, targetAtt.peerId),
            peers: this.listAdmittedPeers(null, meta),
            canvasReady: targetAtt.canvasReady,
            ...this.moderationState(meta, targetAtt.peerId),
            canvasMeta: meta.canvasMeta,
            isPublic: Boolean(meta.isPublic),
            title: meta.title || '',
            hasPassword: Boolean(meta.passwordHash),
            requireApproval: Boolean(meta.requireApproval),
            maxPeers: meta.maxPeers,
            savePolicy: sanitizeSavePolicy(meta.savePolicy),
          });
          this.broadcastAdmitted(
            {
              type: 'peer_joined',
              peer: {
                peerId: targetAtt.peerId,
                role: 'peer',
                name: targetAtt.name,
                joinedAt: targetAtt.joinedAt,
                virtualIp: targetVirtualIp,
              },
            },
            targetAtt.peerId,
          );
          if (meta.isPublic) {
            await this.syncDirectory(meta);
          }
        } else {
          targetWs.serializeAttachment({ ...targetAtt, replaced: true });
          this.sendJson(targetWs, { type: 'join_rejected' });
          try {
            targetWs.close(4003, 'rejected');
          } catch {}
        }
        break;
      }

      case 'kick': {
        if (sender.peerId !== meta.hostPeerId) {
          this.sendJson(ws, { type: 'error', code: 'host_only' });
          return;
        }
        const targetId = typeof msg.targetPeerId === 'string' ? msg.targetPeerId : '';
        if (!targetId || targetId === meta.hostPeerId ||
            (!Object.hasOwn(meta.admittedPeers || {}, targetId) && !Object.hasOwn(meta.knownPeers || {}, targetId))) {
          this.sendJson(ws, { type: 'error', code: 'invalid_kick_target' });
          return;
        }
        await this.removePeer(meta, targetId);
        return;
      }

      case 'handoff_host': {
        if (sender.peerId !== meta.hostPeerId) {
          this.sendJson(ws, { type: 'error', code: 'host_only' });
          return;
        }
        const newHostId = typeof msg.newHostPeerId === 'string' ? msg.newHostPeerId : '';
        const newHostWs = this.findAdmittedSocket(newHostId);
        if (!newHostWs || newHostId === meta.hostPeerId || newHostWs.deserializeAttachment().canvasReady === false) {
          this.sendJson(ws, { type: 'error', code: 'invalid_new_host' });
          return;
        }
        await this.promoteHost(meta, ws, newHostWs);
        break;
      }

      case 'claim_host': {
        if (sender.status !== 'admitted') {
          this.sendJson(ws, { type: 'error', code: 'not_admitted' });
          return;
        }
        const hostOnline = Boolean(this.findAdmittedSocket(meta.hostPeerId));
        if (hostOnline) {
          this.sendJson(ws, { type: 'error', code: 'host_still_online' });
          return;
        }
        const now = Date.now();
        if (meta.hostDisconnectedAt > 0 && now - meta.hostDisconnectedAt < HOST_CLAIM_GRACE_MS) {
          this.sendJson(ws, { type: 'error', code: 'host_grace_period' });
          return;
        }
        // 只允许在线且入房最早的非房主成员接管, 避免并发抢主分叉
        const candidate = this.earliestAdmittedPeer(meta.hostPeerId);
        if (!candidate || candidate.peerId !== sender.peerId) {
          this.sendJson(ws, { type: 'error', code: 'not_next_in_line' });
          return;
        }
        await this.promoteHost(meta, null, ws);
        break;
      }

      case 'leave': {
        if (meta.admittedPeers && meta.admittedPeers[sender.peerId]) {
          delete meta.admittedPeers[sender.peerId];
        }
        if (meta.knownPeers && meta.knownPeers[sender.peerId]) {
          delete meta.knownPeers[sender.peerId];
        }
        ws.serializeAttachment({ ...sender, replaced: true });
        if (sender.peerId === meta.hostPeerId) {
          const candidate = this.earliestAdmittedPeer(meta.hostPeerId);
          const candWs = candidate ? this.findAdmittedSocket(candidate.peerId) : null;
          if (candWs) {
            await this.promoteHost(meta, ws, candWs);
          } else {
            if (!this.deferHostHandoff(meta)) {
              // 房主主动退房且已无任何成员，关闭并清理房间，避免幽灵房间残留或原房主无法再加新房
              if (meta.isPublic) {
                await this.syncDirectory(meta, { forceRemove: true });
              }
              await this.ctx.storage.deleteAll();
              try {
                ws.close(1000, 'left');
              } catch {}
              return;
            }
          }
        }
        if (sender.status === 'admitted') {
          this.broadcastAdmitted(
            { type: 'peer_left', peerId: sender.peerId, reason: 'left' },
            sender.peerId,
          );
          this.notifyNextHostCandidate(meta, sender);
        } else if (sender.status === 'pending') {
          this.sendToAdmittedPeer(meta.hostPeerId, { type: 'join_cancelled', peerId: sender.peerId });
        }
        meta.lastActiveAt = Date.now();
        await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
        if (meta.hostDisconnectedAt) await this.scheduleIdleAlarm(meta);
        if (meta.isPublic) {
          await this.syncDirectory(meta, { excludeWs: ws });
        }
        try {
          ws.close(1000, 'left');
        } catch {}
        return;
      }

      case 'update_room': {
        if (sender.peerId !== meta.hostPeerId) {
          this.sendJson(ws, { type: 'error', code: 'host_only' });
          return;
        }
        const nextIsPublic =
          typeof msg.isPublic === 'boolean' ? msg.isPublic : Boolean(meta.isPublic);
        const nextTitle =
          typeof msg.title === 'string' ? sanitizeTitle(msg.title) : sanitizeTitle(meta.title);
        if (nextIsPublic && !nextTitle) {
          this.sendJson(ws, {
            type: 'error',
            code: 'room_title_required',
            message: 'public room requires a title',
          });
          return;
        }
        const nextRequireApproval =
          typeof msg.requireApproval === 'boolean'
            ? msg.requireApproval
            : Boolean(meta.requireApproval);
        const nextMaxPeers =
          msg.maxPeers !== undefined
            ? parsePositiveInt(msg.maxPeers, meta.maxPeers, 2, MAX_ROOM_CONNECTIONS)
            : meta.maxPeers;
        if (typeof msg.password === 'string') {
          meta.passwordHash = msg.password.length > 0 ? await sha256Hex(msg.password) : '';
        }
        // savePolicy 创建后不可修改, 忽略任何来自 update_room 的修改请求
        meta.isPublic = nextIsPublic;
        meta.title = nextTitle;
        meta.requireApproval = nextRequireApproval;
        meta.maxPeers = nextMaxPeers;
        meta.lastActiveAt = Date.now();
        this.extendRoomTtl(meta, meta.lastActiveAt);
        await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
        this.directoryFingerprint = '';
        await this.syncDirectory(meta);

        this.broadcastAdmitted({
          type: 'room_updated',
          roomCode: meta.roomCode,
          isPublic: Boolean(meta.isPublic),
          title: meta.title || '',
          hasPassword: Boolean(meta.passwordHash),
          requireApproval: Boolean(meta.requireApproval),
          maxPeers: meta.maxPeers,
          savePolicy: sanitizeSavePolicy(meta.savePolicy),
        });
        return;
      }

      case 'close_room': {
        if (sender.peerId !== meta.hostPeerId) {
          this.sendJson(ws, { type: 'error', code: 'host_only' });
          return;
        }
        this.broadcastAll({ type: 'room_closed', reason: 'host_closed' });
        for (const sock of this.ctx.getWebSockets()) {
          const att = sock.deserializeAttachment();
          if (att) sock.serializeAttachment({ ...att, replaced: true });
          try {
            sock.close(4000, 'room_closed');
          } catch {}
        }
        if (meta.isPublic) {
          await this.syncDirectory(meta, { forceRemove: true });
        }
        await this.ctx.storage.deleteAll();
        return;
      }

      default:
        this.sendJson(ws, { type: 'error', code: 'unknown_type' });
        return;
    }

    meta.lastActiveAt = Date.now();
    this.extendRoomTtl(meta, meta.lastActiveAt);
    await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
  }

  sendJoinRequest(host, att) {
    this.sendJson(host, {
      type: 'join_request',
      peer: { peerId: att.peerId, name: att.name, joinedAt: att.joinedAt },
    });
  }

  sendPendingRequests(host) {
    for (const ws of this.ctx.getWebSockets()) {
      const att = ws.deserializeAttachment();
      if (att?.status !== 'pending' || att.replaced) continue;
      this.sendJoinRequest(host, att);
    }
  }

  moderationState(meta, peerId) {
    return {
      kickVoting: true,
      kickVote: voteView(meta.kickVote, peerId),
      removedPeerIds: meta.kickedPeers || [],
    };
  }

  async settleVoteIfDue(meta) {
    const vote = meta.kickVote;
    if (!vote || Date.now() < vote.deadline) return;
    delete meta.kickVote;
    const result = { voteId: vote.id, targetName: vote.targetName };
    if (votePassed(vote)) {
      await this.removePeer(meta, vote.targetId, result);
    } else {
      await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
      this.broadcastAdmitted({ type: 'kick_vote_failed', ...result });
    }
  }

  async removePeer(meta, targetId, result = {}) {
    const target = this.findSocketByPeerId(targetId);
    if (target) target.serializeAttachment({ ...target.deserializeAttachment(), replaced: true });
    delete meta.admittedPeers?.[targetId];
    delete meta.knownPeers?.[targetId];
    meta.kickedPeers ||= [];
    if (!meta.kickedPeers.includes(targetId)) meta.kickedPeers.push(targetId);

    let successor;
    if (targetId === meta.hostPeerId) {
      const candidate = this.earliestAdmittedPeer(targetId);
      successor = candidate && this.findAdmittedSocket(candidate.peerId);
      if (successor) {
        this.assignHost(meta, null, successor);
      } else if (!this.deferHostHandoff(meta)) {
        // The last member was voted out after all others explicitly left.
        meta.hostPeerId = '';
      }
    }
    meta.lastActiveAt = Date.now();
    this.extendRoomTtl(meta, meta.lastActiveAt);
    // A single durable write commits both the ban and any change of host credentials.
    if (meta.hostPeerId) await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    else await this.ctx.storage.deleteAll();
    // peer_left doubles as both the host's acknowledgement and the vote result.
    this.broadcastAdmitted({ type: 'peer_left', peerId: targetId, reason: 'kicked', ...result }, targetId);
    if (target) {
      this.notifyNextHostCandidate(meta, target.deserializeAttachment());
      this.sendJson(target, { type: 'kicked' });
      try { target.close(4005, 'kicked'); } catch {}
    }
    if (successor) this.announceHost(meta, successor);
    if (!meta.hostPeerId) {
      this.broadcastAll({ type: 'room_closed', reason: 'host_closed' });
      for (const sock of this.ctx.getWebSockets()) {
        if (sock !== target) {
          try { sock.close(4000, 'room_closed'); } catch {}
        }
      }
    }
    if (meta.isPublic) await this.syncDirectory(meta, { forceRemove: !meta.hostPeerId });
  }

  deferHostHandoff(meta) {
    const remaining = Object.entries(meta.admittedPeers || {})
      .filter(([id]) => id !== meta.hostPeerId && !meta.kickedPeers?.includes(id))
      .sort((a, b) => a[1].joinedAt - b[1].joinedAt || (a[0] < b[0] ? -1 : 1));
    if (!remaining.length) return false;
    const offline = remaining.find(([id]) => !this.findAdmittedSocket(id));
    // If everyone is still loading, leave the former seat vacant until a
    // snapshot finishes. No connected placeholder gets host credentials.
    if (offline) {
      meta.hostPeerId = offline[0];
      meta.hostName = offline[1].name || offline[0];
    }
    meta.hostToken = randomTokenHex(24);
    meta.hostDisconnectedAt = Date.now();
    meta.pendingHostAuthPeerId = offline?.[0] || '';
    return true;
  }

  notifyNextHostCandidate(meta, departed) {
    // The original claim timer may already have elapsed. Wake only the new
    // first candidate, without polling or delaying an unaffected election.
    if (!meta.hostDisconnectedAt || !meta.hostPeerId || departed.peerId === meta.hostPeerId) return;
    const next = this.earliestAdmittedPeer(meta.hostPeerId);
    if (next && compareJoinOrder(departed, next) < 0) {
      this.sendToAdmittedPeer(next.peerId, { type: 'host_offline', hostPeerId: meta.hostPeerId });
    }
  }

  async webSocketClose(ws) {
    await this.handleSocketDisconnect(ws);
  }

  async webSocketError(ws) {
    await this.handleSocketDisconnect(ws);
  }

  async handleSocketDisconnect(ws) {
    const att = ws.deserializeAttachment();
    if (!att || att.replaced) return;

    const meta = await this.ctx.storage.get(STORAGE_ROOM_KEY);
    if (!meta) return;

    const now = Date.now();
    if (att.status === 'admitted' && meta.admittedPeers?.[att.peerId]) {
      meta.admittedPeers[att.peerId].disconnectedAt = now;
    }
    if (att.peerId === meta.hostPeerId) {
      meta.hostDisconnectedAt = now;
      this.broadcastAdmitted({ type: 'host_offline', hostPeerId: meta.hostPeerId }, att.peerId);
    } else if (att.status === 'admitted') {
      // 仅广播 peer_offline 通知信令暂断, 保留已建立的 P2P 通道等待几秒内无感重连
      this.broadcastAdmitted({ type: 'peer_offline', peerId: att.peerId }, att.peerId);
      this.notifyNextHostCandidate(meta, att);
    } else if (att.status === 'pending') {
      this.sendToAdmittedPeer(meta.hostPeerId, { type: 'join_cancelled', peerId: att.peerId });
    }

    meta.lastActiveAt = now;
    this.extendRoomTtl(meta, now);
    await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    await this.scheduleIdleAlarm(meta);
    if (att.status === 'admitted' && meta.isPublic) {
      await this.syncDirectory(meta, { excludeWs: ws });
    }
  }

  async alarm() {
    return this.ctx.blockConcurrencyWhile(() => this.handleAlarm());
  }

  async handleAlarm() {
    const meta = await this.ctx.storage.get(STORAGE_ROOM_KEY);
    if (!meta) return;

    const now = Date.now();
    const activeCount = this.ctx.getWebSockets().length;
    const idleTtlMs = parsePositiveInt(this.env.IDLE_TTL_MS, 1800000, 60000, 7 * 86400000);
    const pruned = this.pruneGhostPeers(meta);
    const expired = now >= meta.expiresAt;
    const idleExpired = activeCount === 0 && now - meta.lastActiveAt >= idleTtlMs;

    if (expired || idleExpired) {
      // 先发业务消息再关连接: 客户端可立刻给出"房间已过期"的明确提示, 不必等 close 帧
      this.broadcastAll({ type: 'room_closed', reason: 'expired' });
      for (const sock of this.ctx.getWebSockets()) {
        try {
          sock.close(4004, 'expired');
        } catch {}
      }
      if (meta.isPublic) {
        await this.syncDirectory(meta, { forceRemove: true });
      }
      await this.ctx.storage.deleteAll();
      return;
    }

    await this.settleVoteIfDue(meta);
    if (!meta.hostPeerId) return;
    if (meta.hostDisconnectedAt && Date.now() >= meta.hostDisconnectedAt + HOST_FALLBACK_MS) {
      const next = this.fallbackHost(meta);
      if (next) await this.promoteHost(meta, null, next);
    }
    if (pruned) {
      await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    }
    await this.scheduleIdleAlarm(meta);
  }

  async promoteHost(meta, oldHostWs, newHostWs) {
    this.assignHost(meta, oldHostWs, newHostWs);
    await this.ctx.storage.put(STORAGE_ROOM_KEY, meta);
    this.announceHost(meta, newHostWs);
    if (meta.isPublic) await this.syncDirectory(meta);
  }

  assignHost(meta, oldHostWs, newHostWs) {
    const newAtt = newHostWs.deserializeAttachment();
    const newToken = randomTokenHex(24);
    if (oldHostWs) {
      const oldAtt = oldHostWs.deserializeAttachment();
      if (oldAtt) {
        oldHostWs.serializeAttachment({ ...oldAtt, role: 'peer' });
      }
    }
    newHostWs.serializeAttachment({ ...newAtt, role: 'host' });

    meta.hostPeerId = newAtt.peerId;
    meta.hostName = newAtt.name;
    meta.hostToken = newToken;
    meta.hostDisconnectedAt = 0;
    meta.pendingHostAuthPeerId = '';
    meta.lastActiveAt = Date.now();
    this.ensurePeerVirtualIp(meta, meta.hostPeerId);
  }

  announceHost(meta, newHostWs) {
    const hostVirtualIp = this.ensurePeerVirtualIp(meta, meta.hostPeerId);
    this.sendJson(newHostWs, {
      type: 'host_promoted',
      hostPeerId: meta.hostPeerId,
      hostToken: meta.hostToken,
      hostVirtualIp,
    });
    this.sendPendingRequests(newHostWs);
    this.broadcastAdmitted(
      {
        type: 'host_changed',
        hostPeerId: meta.hostPeerId,
        hostName: meta.hostName,
        hostVirtualIp,
      },
      meta.hostPeerId,
    );
  }

  async loadActiveRoom() {
    const meta = await this.ctx.storage.get(STORAGE_ROOM_KEY);
    if (!meta) return null;
    if (Date.now() >= meta.expiresAt) {
      if (meta.isPublic) {
        await this.syncDirectory(meta, { forceRemove: true });
      }
      await this.ctx.storage.deleteAll();
      return null;
    }
    return meta;
  }

  async scheduleIdleAlarm(meta) {
    const idleTtlMs = parsePositiveInt(this.env.IDLE_TTL_MS, 1800000, 60000, 7 * 86400000);
    const election = this.fallbackHost(meta) ? meta.hostDisconnectedAt + HOST_FALLBACK_MS : Infinity;
    const target = Math.min(meta.expiresAt, Date.now() + idleTtlMs, meta.kickVote?.deadline ?? Infinity, election);
    await this.ctx.storage.setAlarm(target);
  }

  /**
   * 有活跃连接时按活动顺延房间过期时间, 受 7 天上限封顶
   * 避免通宵跨夜的长会话在固定 24h TTL 处被无条件切断
   */
  extendRoomTtl(meta, now = Date.now()) {
    const roomTtlMs = parsePositiveInt(this.env.ROOM_TTL_MS, 86400000, 5000, MAX_ROOM_TTL_MS);
    const cap = (Number(meta.createdAt) || now) + MAX_ROOM_TTL_MS;
    const target = Math.min(cap, now + roomTtlMs);
    if (target <= (Number(meta.expiresAt) || 0)) return false;
    meta.expiresAt = target;
    return true;
  }

  /**
   * 惰性清理长时间未回连的成员: 释放昵称占位与自动分配的虚拟 IP
   * 只清扫已无在线连接的条目, 并跳过当前房主与待接任者
   */
  pruneGhostPeers(meta) {
    const admitted = meta?.admittedPeers;
    if (!admitted || typeof admitted !== 'object') return false;
    const now = Date.now();
    const ghostTtlMs = parsePositiveInt(
      this.env.GHOST_PEER_TTL_MS,
      DEFAULT_GHOST_PEER_TTL_MS,
      1000,
      MAX_ROOM_TTL_MS,
    );
    let changed = false;
    for (const [pid, info] of Object.entries(admitted)) {
      if (!info || pid === meta.hostPeerId || pid === meta.pendingHostAuthPeerId) continue;
      const disconnectedAt = Number(info.disconnectedAt) || 0;
      if (disconnectedAt <= 0 || now - disconnectedAt < ghostTtlMs) continue;
      if (this.findSocketByPeerId(pid)) continue;
      delete admitted[pid];
      changed = true;
    }
    return changed;
  }

  async syncDirectory(
    meta,
    { forceRemove = false, peerCountOverride = null, expiresAtOverride = null, excludeWs = null } = {},
  ) {
    if (!this.env.DIRECTORY || !meta?.roomCode) return;
    try {
      const stub = this.env.DIRECTORY.get(this.env.DIRECTORY.idFromName('global'));
      if (forceRemove || !meta.isPublic || !meta.title) {
        this.directoryFingerprint = '';
        await stub.fetch('https://directory/remove', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ roomCode: meta.roomCode }),
        });
        return;
      }
      const peerCount =
        peerCountOverride !== null ? peerCountOverride : this.listAdmittedPeers(excludeWs).length;
      if (peerCount <= 0) {
        this.directoryFingerprint = '';
        await stub.fetch('https://directory/remove', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ roomCode: meta.roomCode }),
        });
        return;
      }
      const expiresAt = expiresAtOverride || meta.expiresAt;
      const canvasWidth = Number(meta.canvasMeta?.width) || 0;
      const canvasHeight = Number(meta.canvasMeta?.height) || 0;
      const savePolicy = sanitizeSavePolicy(meta.savePolicy);
      // 大厅目录节流: 仅当展示字段真正变化或过期时间跨过 5 分钟桶时才写库,
      // 避免每次心跳/信令都触发一次 DELETE + INSERT
      const fingerprint = [
        meta.title,
        meta.hostName,
        peerCount,
        meta.maxPeers,
        meta.passwordHash ? 1 : 0,
        meta.requireApproval ? 1 : 0,
        savePolicy,
        canvasWidth,
        canvasHeight,
        Math.floor(expiresAt / 300000),
      ].join('|');
      if (this.directoryFingerprint === fingerprint) return;
      this.directoryFingerprint = fingerprint;
      await stub.fetch('https://directory/upsert', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          roomCode: meta.roomCode,
          title: meta.title,
          hostName: meta.hostName,
          peerCount,
          maxPeers: meta.maxPeers,
          hasPassword: Boolean(meta.passwordHash),
          requireApproval: Boolean(meta.requireApproval),
          savePolicy,
          canvasWidth,
          canvasHeight,
          createdAt: meta.createdAt,
          updatedAt: Date.now(),
          expiresAt,
        }),
      });
    } catch {}
  }

  ensureMeshMetadata(meta) {
    if (!meta.meshSubnetByte) {
      meta.meshSubnetByte = deriveMeshSubnetByte(meta.roomCode || '');
    }
    if (!meta.meshPort) {
      meta.meshPort = deriveMeshPort(meta.roomCode || '');
    }
    if (!meta.meshNetwork) {
      meta.meshNetwork = `rvp-${meta.roomCode || '000000'}`;
    }
    if (!meta.meshSecret) {
      meta.meshSecret = randomTokenHex(12);
    }
    if (!meta.nextIpOctet || meta.nextIpOctet < 10) {
      meta.nextIpOctet = 10;
    }
  }

  ensurePeerVirtualIp(meta, peerId) {
    this.ensureMeshMetadata(meta);
    if (!meta.admittedPeers || typeof meta.admittedPeers !== 'object') {
      meta.admittedPeers = {};
    }
    const existing = meta.admittedPeers[peerId]?.virtualIp;
    if (existing) return existing;

    const used = new Set();
    for (const info of Object.values(meta.admittedPeers)) {
      if (info && info.virtualIp) used.add(info.virtualIp);
    }
    const prevKnownIp = meta.knownPeers?.[peerId]?.virtualIp;
    if (prevKnownIp && !used.has(prevKnownIp)) {
      return prevKnownIp;
    }
    let octet = meta.nextIpOctet;
    for (let i = 0; i < 240; i += 1) {
      if (octet < 10 || octet > 249) octet = 10;
      const candidate = `10.144.${meta.meshSubnetByte}.${octet}`;
      octet += 1;
      if (!used.has(candidate)) {
        meta.nextIpOctet = octet > 249 ? 10 : octet;
        if (!meta.admittedPeers[peerId]) {
          meta.admittedPeers[peerId] = { name: peerId, joinedAt: Date.now(), disconnectedAt: 0 };
        }
        meta.admittedPeers[peerId].virtualIp = candidate;
        return candidate;
      }
    }
    return `10.144.${meta.meshSubnetByte}.250`;
  }

  buildEasyTierPayload(meta, selfPeerId) {
    this.ensureMeshMetadata(meta);
    const selfVirtualIp = this.ensurePeerVirtualIp(meta, selfPeerId);
    const hostVirtualIp = meta.admittedPeers?.[meta.hostPeerId] ? this.ensurePeerVirtualIp(meta, meta.hostPeerId) : '';
    return {
      networkName: meta.meshNetwork,
      networkSecret: meta.meshSecret,
      selfVirtualIp,
      hostVirtualIp,
      meshPort: meta.meshPort,
      relayPeers: parseRelayPeers(this.env),
      relayMeta: parseRelayMeta(this.env),
      stunServers: parseStunServers(this.env),
      stunServersV6: parseStunV6Servers(this.env),
    };
  }

  listAdmittedPeers(excludeWs = null, meta = null) {
    const peers = [];
    for (const ws of this.ctx.getWebSockets()) {
      if (excludeWs && ws === excludeWs) continue;
      const att = ws.deserializeAttachment();
      if (att && !att.replaced && att.status === 'admitted' && ws.readyState === WebSocket.OPEN) {
        const virtualIp = meta ? this.ensurePeerVirtualIp(meta, att.peerId) : (att.virtualIp || '');
        peers.push({
          peerId: att.peerId,
          role: att.role,
          name: att.name,
          joinedAt: att.joinedAt,
          virtualIp,
        });
      }
    }
    peers.sort(compareJoinOrder);
    return peers;
  }

  hostCandidates(excludePeerId) {
    return this.ctx.getWebSockets()
      .filter((ws) => ws.readyState === WebSocket.OPEN)
      .map((ws) => ws.deserializeAttachment())
      .filter((p) => p?.status === 'admitted' && !p.replaced && p.peerId !== excludePeerId)
      .sort(compareJoinOrder);
  }

  earliestAdmittedPeer(excludePeerId) {
    return this.hostCandidates(excludePeerId).find((p) => p.canvasReady !== false) || null;
  }

  fallbackHost(meta) {
    if (!meta.hostDisconnectedAt || this.findAdmittedSocket(meta.hostPeerId)) return null;
    const peers = this.hostCandidates(meta.hostPeerId);
    // A legacy client first in line may be silent because it has no canvas.
    // Only bypass its claim timer if a loading peer ahead of it blocked the timer.
    const next = peers.find((p) => p.canvasReady === true) ??
      (peers[0]?.canvasReady === false ? peers.find((p) => p.canvasReady === undefined) : null);
    return next ? this.findAdmittedSocket(next.peerId) : null;
  }

  isNicknameTaken(meta, candidateName, excludePeerId = '') {
    const norm = String(candidateName || '').trim().toLowerCase();
    if (!norm) return false;
    for (const ws of this.ctx.getWebSockets()) {
      const att = ws.deserializeAttachment();
      if (!att || att.replaced || att.peerId === excludePeerId) continue;
      if (String(att.name || '').trim().toLowerCase() === norm) {
        return true;
      }
    }
    const admitted = meta?.admittedPeers || {};
    for (const [pId, info] of Object.entries(admitted)) {
      if (pId === excludePeerId) continue;
      if (String(info?.name || '').trim().toLowerCase() === norm) {
        return true;
      }
    }
    return false;
  }

  findSocketByPeerId(peerId) {
    if (!peerId) return null;
    for (const ws of this.ctx.getWebSockets(peerId)) {
      const att = ws.deserializeAttachment();
      if (att && !att.replaced && ws.readyState === WebSocket.OPEN) return ws;
    }
    return null;
  }

  findAdmittedSocket(peerId) {
    const ws = this.findSocketByPeerId(peerId);
    if (!ws) return null;
    const att = ws.deserializeAttachment();
    return att && att.status === 'admitted' ? ws : null;
  }

  sendToAdmittedPeer(peerId, payload) {
    const ws = this.findAdmittedSocket(peerId);
    if (!ws) return false;
    return this.sendJson(ws, payload);
  }

  broadcastAdmitted(payload, excludePeerId = '') {
    const raw = JSON.stringify(payload);
    for (const ws of this.ctx.getWebSockets()) {
      const att = ws.deserializeAttachment();
      if (!att || att.replaced || att.status !== 'admitted') continue;
      if (excludePeerId && att.peerId === excludePeerId) continue;
      try {
        ws.send(raw);
      } catch {}
    }
  }

  broadcastAll(payload) {
    const raw = JSON.stringify(payload);
    for (const ws of this.ctx.getWebSockets()) {
      const att = ws.deserializeAttachment();
      if (!att || att.replaced) continue;
      try {
        ws.send(raw);
      } catch {}
    }
  }

  sendJson(ws, payload) {
    try {
      ws.send(JSON.stringify(payload));
      return true;
    } catch {
      return false;
    }
  }
}
