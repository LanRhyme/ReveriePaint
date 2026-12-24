/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.collab

import com.reverie.paint.model.CollabRole
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SignalingCanvasTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}"
    private val requests = LinkedBlockingQueue<Pair<String, String>>()

    @Before
    fun start() {
        // Capture actual HTTP and WebSocket upgrade requests without opening a data channel.
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests.add(exchange.requestURI.toString() to body)
            val error = """{"ok":false,"error":"infinite_canvas_requires_update"}""".toByteArray()
            exchange.sendResponseHeaders(409, error.size.toLong())
            exchange.responseBody.use { it.write(error) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun nextRequest() = checkNotNull(requests.poll(5, TimeUnit.SECONDS))

    @Test
    fun `only infinite rooms add a canvas flag to the existing metadata`() = runBlocking {
        val client = SignalingClient(this)
        for (infinite in listOf(false, true)) {
            client.createRoom(base, "p_host0001", "Host", "", false, 4, 512, 256, infiniteCanvas = infinite)
            val (path, body) = nextRequest()
            assertEquals("/c/v1/rooms", path)
            val meta = JSONObject(body).getJSONObject("canvasMeta")
            assertEquals(512, meta.getInt("width"))
            assertEquals(256, meta.getInt("height"))
            if (infinite) assertEquals(true, meta.get("infiniteCanvas")) else assertFalse(meta.has("infiniteCanvas"))
        }
    }

    @Test
    fun `room queries and both socket roles advertise support including reconnects`() = runBlocking {
        val client = SignalingClient(this)
        val result = client.fetchRoomInfo(base, "ABC234")
        assertEquals("infinite_canvas_requires_update", result.exceptionOrNull()?.message)
        assertEquals("/c/v1/rooms/ABC234/info?infiniteCanvas=1", nextRequest().first)
        val listener = Proxy.newProxyInstance(
            SignalingEventListener::class.java.classLoader,
            arrayOf(SignalingEventListener::class.java),
        ) { _, _, _ -> null } as SignalingEventListener
        try {
            for (role in listOf(CollabRole.HOST, CollabRole.PEER)) {
                client.connectWebSocket(base, "ABC234", "p_test0001", role, "host", "Test", null, listener, "peer")
                val url = (base + nextRequest().first).toHttpUrl()
                assertEquals("/c/v1/rooms/ABC234/ws", url.encodedPath)
                assertEquals("1", url.queryParameter("infiniteCanvas"))
                assertEquals(if (role == CollabRole.HOST) "1" else "0", url.queryParameter("canvasReady"))
                assertEquals("peer", url.queryParameter("pt"))
            }
            client.connectWebSocket(
                base, "ABC234", "p_test0001", CollabRole.PEER, null, "Test", null, listener, "peer", canvasReady = true,
            )
            assertEquals("1", (base + nextRequest().first).toHttpUrl().queryParameter("canvasReady"))
        } finally {
            client.disconnect()
        }
    }
}
