/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.collab

import com.reverie.paint.model.CollabKickVote
import com.reverie.paint.model.CollabPendingRequest
import com.reverie.paint.model.CollabPeer
import com.reverie.paint.model.CollabPeerSummary
import com.reverie.paint.model.CollabPublicRoom
import com.reverie.paint.model.CollabRole
import com.reverie.paint.model.CollabRoomSettingsSnapshot
import com.reverie.paint.model.CollabRoomSummary
import com.reverie.paint.model.CollabSavePolicy
import com.reverie.paint.model.CollabTopologyPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CreatedRoomResponse(
    val roomCode: String,
    val hostPeerId: String,
    val hostToken: String,
    val iceServersJson: String,
    val expiresInMs: Long,
    val easyTierJson: String = "{}",
    val title: String = "",
    val savePolicy: CollabSavePolicy = CollabSavePolicy.ALL,
)

interface SignalingEventListener {
    fun onWelcome(
        roomCode: String,
        selfPeerId: String,
        hostPeerId: String,
        status: String,
        iceServersJson: String,
        peers: List<CollabPeer>,
        canvasWidth: Int,
        canvasHeight: Int,
        easyTierJson: String = "{}",
        peerToken: String = "",
        roomSettings: CollabRoomSettingsSnapshot? = null,
    )

    fun onAdmitted(
        roomCode: String,
        selfPeerId: String,
        hostPeerId: String,
        iceServersJson: String,
        peers: List<CollabPeer>,
        canvasWidth: Int,
        canvasHeight: Int,
        easyTierJson: String = "{}",
        peerToken: String = "",
        roomSettings: CollabRoomSettingsSnapshot? = null,
    )

    fun onRoomUpdated(settings: CollabRoomSettingsSnapshot) {}
    fun onJoinRequest(request: CollabPendingRequest)
    fun onJoinCancelled(peerId: String)
    fun onPeerJoined(peer: CollabPeer)
    fun onPeerLeft(peerId: String, reason: String, voteId: String, targetName: String)
    fun onModerationState(
        supported: Boolean,
        vote: CollabKickVote?,
        removed: Set<String>,
        canvasReady: Boolean?,
    )
    fun onVoteStarted(vote: CollabKickVote)
    fun onVoteFailed(voteId: String, targetName: String)
    fun onPeerOffline(peerId: String)
    fun onPeerOnline(peerId: String)
    fun onSignal(fromPeerId: String, payloadJson: String)
    fun onSignalUndelivered(targetPeerId: String)
    fun onHostChanged(newHostPeerId: String, hostToken: String?, hostVirtualIp: String = "")
    fun onHostOffline(hostPeerId: String)
    fun onHostOnline(hostPeerId: String, peer: CollabPeer? = null)
    fun onRejected()
    fun onKicked()
    fun onRoomClosed(reason: String)
    fun onError(code: String, message: String)
    fun onSocketClosed(code: Int, reason: String)
}

/**
 * Cloudflare Worker + Durable Objects 信令客户端 (HTTP 建房/探查 + WebSocket 交换 SDP/ICE)。
 * 严格遵守不上传任何画布内容与笔画数据的边界: 仅用于建联与房间控制。
 */
class SignalingClient(
    private val scope: CoroutineScope,
) {
    private val http = OkHttpClient.Builder()
        // 移动网络下 TLS + WS 握手偶发 10s 以上, 连接超时放宽, 避免刚建立就被判失败
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var lastInboundMs: Long = 0L
    private var pingJob: Job? = null

    suspend fun createRoom(
        baseUrl: String,
        hostPeerId: String,
        hostName: String,
        password: String,
        requireApproval: Boolean,
        maxPeers: Int,
        canvasWidth: Int,
        canvasHeight: Int,
        isPublic: Boolean = false,
        title: String = "",
        savePolicy: CollabSavePolicy = CollabSavePolicy.ALL,
        infiniteCanvas: Boolean = false,
    ): Result<CreatedRoomResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = normalizeBaseUrl(baseUrl)
            val cleanTitle = CollabTopologyPolicy.sanitizeRoomTitle(title)
            val bodyJson = JSONObject().apply {
                put("hostPeerId", hostPeerId)
                put("hostName", hostName)
                if (password.isNotEmpty()) put("password", password)
                put("requireApproval", requireApproval)
                put("maxPeers", maxPeers)
                put("isPublic", isPublic)
                if (cleanTitle.isNotEmpty()) put("title", cleanTitle)
                put("savePolicy", savePolicy.wireValue)
                put("canvasMeta", JSONObject().apply {
                    put("width", canvasWidth)
                    put("height", canvasHeight)
                    if (infiniteCanvas) put("infiniteCanvas", true)
                })
            }
            val req = Request.Builder()
                .url("$cleanBase/c/v1/rooms")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = JSONObject(text.ifEmpty { "{}" })
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    throw IllegalStateException(json.optString("error", "http_${resp.code}"))
                }
                CreatedRoomResponse(
                    roomCode = json.getString("roomCode"),
                    hostPeerId = json.getString("hostPeerId"),
                    hostToken = json.getString("hostToken"),
                    iceServersJson = json.optJSONArray("iceServers")?.toString() ?: "[]",
                    expiresInMs = json.optLong("expiresInMs", 86400_000L),
                    easyTierJson = json.optJSONObject("easyTier")?.toString() ?: "{}",
                    title = json.optString("title", cleanTitle),
                    savePolicy = CollabSavePolicy.fromWire(json.optString("savePolicy")),
                )
            }
        }
    }

    suspend fun fetchRoomInfo(
        baseUrl: String,
        roomCode: String,
    ): Result<CollabRoomSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = normalizeBaseUrl(baseUrl)
            val normCode = CollabTopologyPolicy.normalizeRoomCode(roomCode)
            val req = Request.Builder()
                .url("$cleanBase/c/v1/rooms/$normCode/info?$INFINITE_CANVAS_CAPABILITY=1")
                .get()
                .build()
            executeWithRetry(req, attempts = 2).use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = JSONObject(text.ifEmpty { "{}" })
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    throw IllegalStateException(json.optString("error", "http_${resp.code}"))
                }
                val meta = json.optJSONObject("canvasMeta")
                val namesArr = json.optJSONArray("peerNames")
                val peerNames = buildList {
                    if (namesArr != null) {
                        for (i in 0 until namesArr.length()) {
                            val n = namesArr.optString(i).trim()
                            if (n.isNotEmpty()) add(n)
                        }
                    }
                }
                val peersArr = json.optJSONArray("peers")
                val peers = buildList {
                    if (peersArr != null) {
                        for (i in 0 until peersArr.length()) {
                            val po = peersArr.optJSONObject(i) ?: continue
                            val pid = po.optString("peerId").trim()
                            val pName = po.optString("name").trim()
                            if (pid.isNotEmpty() && pName.isNotEmpty()) {
                                add(CollabPeerSummary(peerId = pid, name = pName))
                            }
                        }
                    }
                }
                CollabRoomSummary(
                    roomCode = json.getString("roomCode"),
                    hostPeerId = json.getString("hostPeerId"),
                    hostName = json.optString("hostName", "Host"),
                    requireApproval = json.optBoolean("requireApproval", false),
                    hasPassword = json.optBoolean("hasPassword", false),
                    maxPeers = json.optInt("maxPeers", 16),
                    peerCount = json.optInt("peerCount", 0),
                    canvasWidth = meta?.optInt("width", 0) ?: 0,
                    canvasHeight = meta?.optInt("height", 0) ?: 0,
                    peerNames = peerNames,
                    peers = peers,
                    isPublic = json.optBoolean("isPublic", false),
                    title = json.optString("title", ""),
                    savePolicy = CollabSavePolicy.fromWire(json.optString("savePolicy")),
                )
            }
        }
    }

    suspend fun fetchPublicRooms(
        baseUrl: String,
        limit: Int = 50,
    ): Result<List<CollabPublicRoom>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = normalizeBaseUrl(baseUrl)
            val safeLimit = limit.coerceIn(1, 100)
            val req = Request.Builder()
                .url("$cleanBase/c/v1/rooms?limit=$safeLimit")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val json = JSONObject(text.ifEmpty { "{}" })
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    throw IllegalStateException(json.optString("error", "http_${resp.code}"))
                }
                val arr = json.optJSONArray("rooms") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val code = CollabTopologyPolicy.normalizeRoomCode(obj.optString("roomCode"))
                        val title = obj.optString("title").trim()
                        if (!CollabTopologyPolicy.isValidRoomCode(code) || title.isEmpty()) continue
                        add(
                            CollabPublicRoom(
                                roomCode = code,
                                title = title,
                                hostName = obj.optString("hostName", "Host"),
                                peerCount = obj.optInt("peerCount", 1).coerceAtLeast(0),
                                maxPeers = obj.optInt("maxPeers", 16).coerceAtLeast(2),
                                hasPassword = obj.optBoolean("hasPassword", false),
                                requireApproval = obj.optBoolean("requireApproval", false),
                                savePolicy = CollabSavePolicy.fromWire(obj.optString("savePolicy")),
                                canvasWidth = obj.optInt("canvasWidth", 0),
                                canvasHeight = obj.optInt("canvasHeight", 0),
                                createdAt = obj.optLong("createdAt", 0L),
                                updatedAt = obj.optLong("updatedAt", 0L),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun connectWebSocket(
        baseUrl: String,
        roomCode: String,
        peerId: String,
        role: CollabRole,
        hostToken: String?,
        name: String,
        password: String?,
        listener: SignalingEventListener,
        peerToken: String? = null,
        canvasReady: Boolean = role == CollabRole.HOST,
    ) {
        disconnect()
        val cleanBase = normalizeBaseUrl(baseUrl)
        val normCode = CollabTopologyPolicy.normalizeRoomCode(roomCode)
        val httpUrl = "$cleanBase/c/v1/rooms/$normCode/ws".toHttpUrlOrNull()
            ?: run {
                listener.onError("invalid_url", "Invalid signaling URL")
                return
            }
        val urlBuilder = httpUrl.newBuilder()
            .addQueryParameter("peerId", peerId)
            .addQueryParameter(INFINITE_CANVAS_CAPABILITY, "1")
            .addQueryParameter("canvasReady", if (canvasReady) "1" else "0")
            .addQueryParameter("role", if (role == CollabRole.HOST) "host" else "peer")
            .addQueryParameter("name", name)
        if (!hostToken.isNullOrEmpty() && role == CollabRole.HOST) {
            urlBuilder.addQueryParameter("token", hostToken)
        }
        if (!peerToken.isNullOrEmpty()) {
            urlBuilder.addQueryParameter("pt", peerToken)
        }
        if (!password.isNullOrEmpty()) {
            urlBuilder.addQueryParameter("pw", password)
        }
        val wsUrl = urlBuilder.build().toString()
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")

        val req = Request.Builder().url(wsUrl).build()
        val ws = http.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (this@SignalingClient.webSocket !== webSocket) return
                    lastInboundMs = android.os.SystemClock.elapsedRealtime()
                    startKeepAlive(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (this@SignalingClient.webSocket !== webSocket) return
                    lastInboundMs = android.os.SystemClock.elapsedRealtime()
                    if (text == "pong") return
                    handleIncomingJson(text, listener)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (this@SignalingClient.webSocket !== webSocket) return
                    stopKeepAlive()
                    listener.onSocketClosed(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (this@SignalingClient.webSocket !== webSocket) return
                    stopKeepAlive()
                    val code = response?.code
                    if (response != null && code != null && code in 400..499) {
                        val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        val errJson = runCatching { JSONObject(errBody.ifEmpty { "{}" }) }.getOrNull()
                        val errCode = errJson?.optString("error").orEmpty().ifBlank { "http_$code" }
                        val errMsg = errJson?.optString("message").orEmpty()
                        listener.onError(errCode, errMsg)
                        return
                    }
                    listener.onError("ws_failure", t.message ?: "WebSocket connection failed")
                }
            },
        )
        webSocket = ws
    }

    fun sendSignal(targetPeerId: String, payload: JSONObject): Boolean =
        sendJson(
            JSONObject().apply {
                put("type", "signal")
                put("to", targetPeerId)
                put("payload", payload)
            },
        )

    fun approvePeer(targetPeerId: String): Boolean =
        sendJson(JSONObject().apply { put("type", "approve"); put("targetPeerId", targetPeerId) })

    fun rejectPeer(targetPeerId: String): Boolean =
        sendJson(JSONObject().apply { put("type", "reject"); put("targetPeerId", targetPeerId) })

    fun startKickVote(targetPeerId: String): Boolean = sendJson(
        JSONObject().put("type", "start_kick_vote").put("targetPeerId", targetPeerId),
    )

    fun castKickVote(voteId: String, approve: Boolean): Boolean = sendJson(
        JSONObject().put("type", "cast_kick_vote").put("voteId", voteId).put("approve", approve),
    )

    fun kickPeer(targetPeerId: String): Boolean =
        sendJson(JSONObject().apply { put("type", "kick"); put("targetPeerId", targetPeerId) })

    fun handoffHost(newHostPeerId: String): Boolean =
        sendJson(JSONObject().apply { put("type", "handoff_host"); put("newHostPeerId", newHostPeerId) })

    fun claimHost(): Boolean =
        sendJson(JSONObject().apply { put("type", "claim_host") })

    fun setCanvasReady(ready: Boolean): Boolean =
        sendJson(JSONObject().put("type", "canvas_ready").put("ready", ready))

    fun updateRoom(
        isPublic: Boolean,
        title: String,
        requireApproval: Boolean,
        maxPeers: Int,
        passwordUpdate: String? = null,
    ): Boolean = sendJson(
        JSONObject().apply {
            put("type", "update_room")
            put("isPublic", isPublic)
            put("title", CollabTopologyPolicy.sanitizeRoomTitle(title))
            put("requireApproval", requireApproval)
            put("maxPeers", maxPeers)
            if (passwordUpdate != null) {
                put("password", passwordUpdate)
            }
        },
    )

    fun probeAliveNow(onDead: () -> Unit) {
        val ws = webSocket
        if (ws == null) {
            onDead()
            return
        }
        scope.launch(Dispatchers.IO) {
            val sentAt = nowMs()
            val sent = runCatching { ws.send("ping") }.getOrDefault(false)
            if (!sent) {
                ws.cancel()
                onDead()
                return@launch
            }
            while (isActive) {
                delay(250L)
                if (webSocket !== ws) return@launch
                if (lastInboundMs >= sentAt) return@launch
                if (nowMs() - sentAt >= 2_500L) {
                    ws.cancel()
                    onDead()
                    return@launch
                }
            }
        }
    }

    fun closeRoom(): Boolean =
        sendJson(JSONObject().apply { put("type", "close_room") })

    fun sendLeave(): Boolean =
        sendJson(JSONObject().apply { put("type", "leave") })

    fun disconnect(gracefulLeave: Boolean = false) {
        if (gracefulLeave) {
            runCatching { sendLeave() }
        }
        stopKeepAlive()
        val ws = webSocket
        webSocket = null
        try {
            ws?.close(1000, if (gracefulLeave) "client_leave" else "client_disconnect")
        } catch (_: Throwable) {
        }
    }

    /** 幂等的 HTTP 探测请求: 仅对网络层异常重试, HTTP 业务错误直接返回 */
    private fun executeWithRetry(req: Request, attempts: Int): Response {
        var lastError: java.io.IOException? = null
        for (attempt in 0 until attempts.coerceAtLeast(1)) {
            try {
                return http.newCall(req).execute()
            } catch (err: java.io.IOException) {
                lastError = err
                if (attempt + 1 < attempts) {
                    runCatching { Thread.sleep(600L * (attempt + 1)) }
                }
            }
        }
        throw lastError ?: java.io.IOException("request failed")
    }

    private fun sendJson(obj: JSONObject): Boolean = webSocket?.send(obj.toString()) == true

    private fun startKeepAlive(ws: WebSocket) {
        pingJob?.cancel()
        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(KEEPALIVE_INTERVAL_MS)
                if (webSocket !== ws) break
                val idleMs = nowMs() - lastInboundMs
                if (lastInboundMs > 0L && idleMs > KEEPALIVE_IDLE_TIMEOUT_MS) {
                    // 熄屏/切后台恢复时 elapsedRealtime 会把休眠时长算进 idle,
                    // 先补发一次 ping 并等 5s 观察窗, 收到 pong 说明连接仍健康, 不误杀
                    if (!probeAlive(ws)) {
                        ws.cancel()
                        break
                    }
                    continue
                }
                // 文本 "ping" 触发 Cloudflare DO AutoResponse 边缘直接回 "pong", 零计算账单
                ws.send("ping")
            }
        }
    }

    /** 连接空闲超时后的探活: ping 后最多等 5s, 期间收到任意下行即判定存活 */
    private suspend fun probeAlive(ws: WebSocket): Boolean {
        val sentAt = nowMs()
        if (!ws.send("ping")) return false
        while (true) {
            delay(KEEPALIVE_PROBE_POLL_MS)
            if (webSocket !== ws) return false
            if (lastInboundMs >= sentAt) return true
            if (nowMs() - sentAt >= KEEPALIVE_PROBE_WAIT_MS) return false
        }
    }

    private fun nowMs(): Long = android.os.SystemClock.elapsedRealtime()

    private fun stopKeepAlive() {
        pingJob?.cancel()
        pingJob = null
    }

    private fun handleIncomingJson(raw: String, listener: SignalingEventListener) {
        val msg = try {
            JSONObject(raw)
        } catch (_: Throwable) {
            return
        }
        when (msg.optString("type")) {
            "welcome" -> {
                val meta = msg.optJSONObject("canvasMeta")
                listener.onWelcome(
                    roomCode = msg.optString("roomCode"),
                    selfPeerId = msg.optString("selfPeerId"),
                    hostPeerId = msg.optString("hostPeerId"),
                    status = msg.optString("status", "admitted"),
                    iceServersJson = msg.optJSONArray("iceServers")?.toString() ?: "[]",
                    peers = parsePeers(msg.optJSONArray("peers")),
                    canvasWidth = meta?.optInt("width", 0) ?: 0,
                    canvasHeight = meta?.optInt("height", 0) ?: 0,
                    easyTierJson = msg.optJSONObject("easyTier")?.toString() ?: "{}",
                    peerToken = msg.optString("peerToken"),
                    roomSettings = parseRoomSettings(msg),
                )
            }
            "admitted" -> {
                val meta = msg.optJSONObject("canvasMeta")
                listener.onAdmitted(
                    roomCode = msg.optString("roomCode"),
                    selfPeerId = msg.optString("selfPeerId"),
                    hostPeerId = msg.optString("hostPeerId"),
                    iceServersJson = msg.optJSONArray("iceServers")?.toString() ?: "[]",
                    peers = parsePeers(msg.optJSONArray("peers")),
                    canvasWidth = meta?.optInt("width", 0) ?: 0,
                    canvasHeight = meta?.optInt("height", 0) ?: 0,
                    easyTierJson = msg.optJSONObject("easyTier")?.toString() ?: "{}",
                    peerToken = msg.optString("peerToken"),
                    roomSettings = parseRoomSettings(msg),
                )
            }
            "room_updated" -> listener.onRoomUpdated(parseRoomSettings(msg))
            "join_cancelled" -> listener.onJoinCancelled(msg.optString("peerId"))
            "join_request" -> {
                val p = msg.optJSONObject("peer") ?: return
                listener.onJoinRequest(
                    CollabPendingRequest(
                        peerId = p.getString("peerId"),
                        name = p.optString("name", "Artist"),
                        joinedAt = p.optLong("joinedAt", 0L),
                    ),
                )
            }
            "peer_joined" -> {
                val p = msg.optJSONObject("peer") ?: return
                listener.onPeerJoined(parsePeerObj(p))
            }
            "peer_left" -> listener.onPeerLeft(
                peerId = msg.optString("peerId"),
                reason = msg.optString("reason", "disconnected"),
                voteId = msg.optString("voteId"),
                targetName = msg.optString("targetName"),
            )
            "kick_vote_started" -> CollabKickVote.parse(msg, android.os.SystemClock.elapsedRealtime())
                ?.let { listener.onVoteStarted(it) }
            "kick_vote_failed" -> listener.onVoteFailed(msg.optString("voteId"), msg.optString("targetName"))
            "peer_offline" -> listener.onPeerOffline(msg.optString("peerId"))
            "peer_online" -> listener.onPeerOnline(msg.optString("peerId"))
            "signal" -> {
                val from = msg.optString("from")
                val payload = msg.optJSONObject("payload")?.toString() ?: return
                listener.onSignal(from, payload)
            }
            "signal_undelivered" -> listener.onSignalUndelivered(msg.optString("to"))
            "host_promoted" -> listener.onHostChanged(
                newHostPeerId = msg.optString("hostPeerId"),
                hostToken = msg.optString("hostToken").takeIf { it.isNotEmpty() },
                hostVirtualIp = msg.optString("hostVirtualIp"),
            )
            "host_changed" -> listener.onHostChanged(
                newHostPeerId = msg.optString("hostPeerId"),
                hostToken = null,
                hostVirtualIp = msg.optString("hostVirtualIp"),
            )
            "host_offline" -> listener.onHostOffline(msg.optString("hostPeerId"))
            "host_online" -> listener.onHostOnline(
                msg.optString("hostPeerId"),
                msg.optJSONObject("peer")?.let(::parsePeerObj),
            )
            "join_rejected" -> listener.onRejected()
            "kicked" -> listener.onKicked()
            "room_closed" -> listener.onRoomClosed(msg.optString("reason", "closed"))
            "error" -> listener.onError(msg.optString("code", "error"), msg.optString("message", ""))
        }
        if (msg.optString("type") == "admitted" ||
            (msg.optString("type") == "welcome" && msg.optString("status") == "admitted")
        ) {
            val ids = msg.optJSONArray("removedPeerIds")
            val removed = buildSet {
                if (ids != null) {
                    for (i in 0 until ids.length()) {
                        val id = ids.optString(i)
                        if (id.isNotBlank() && ',' !in id) add(id)
                    }
                }
            }
            listener.onModerationState(
                msg.optBoolean("kickVoting", false),
                CollabKickVote.parse(msg.optJSONObject("kickVote"), android.os.SystemClock.elapsedRealtime()),
                removed,
                msg.opt("canvasReady") as? Boolean,
            )
        }
    }

    private fun parseRoomSettings(msg: JSONObject): CollabRoomSettingsSnapshot =
        CollabRoomSettingsSnapshot(
            isPublic = msg.optBoolean("isPublic", false),
            title = msg.optString("title", ""),
            hasPassword = msg.optBoolean("hasPassword", false),
            requireApproval = msg.optBoolean("requireApproval", false),
            maxPeers = msg.optInt("maxPeers", 10).coerceIn(2, 32),
            savePolicy = CollabSavePolicy.fromWire(msg.optString("savePolicy")),
        )

    private fun parsePeers(arr: JSONArray?): List<CollabPeer> {
        if (arr == null) return emptyList()
        val list = ArrayList<CollabPeer>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { list.add(parsePeerObj(it)) }
        }
        return list
    }

    private fun parsePeerObj(p: JSONObject): CollabPeer {
        val role = if (p.optString("role") == "host") CollabRole.HOST else CollabRole.PEER
        val peerId = p.getString("peerId")
        return CollabPeer(
            peerId = peerId,
            name = p.optString("name", "Artist"),
            role = role,
            joinedAt = p.optLong("joinedAt", 0L),
            virtualIp = p.optString("virtualIp"),
        )
    }

    private fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/')

    companion object {
        // Client capability, independent of the currently open document. Reconnects skip /info.
        private const val INFINITE_CANVAS_CAPABILITY = "infiniteCanvas"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val KEEPALIVE_INTERVAL_MS = 20_000L
        private const val KEEPALIVE_IDLE_TIMEOUT_MS = 35_000L
        private const val KEEPALIVE_PROBE_WAIT_MS = 5_000L
        private const val KEEPALIVE_PROBE_POLL_MS = 500L
    }
}
