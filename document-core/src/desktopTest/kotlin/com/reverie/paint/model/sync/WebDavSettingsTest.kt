// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.sync

import com.reverie.paint.document.MAX_MANIFEST_BYTES
import com.reverie.paint.model.backup.BackupCategory.*
import com.reverie.paint.model.backup.SettingsBackup
import com.reverie.paint.model.backup.SettingsTransfer.*
import kotlin.test.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject

/** A terminal application interceptor handles every request. No DNS lookup or socket is ever needed. */
class WebDavSettingsTest {
    private val requests = mutableListOf<String>()
    private val files = mutableMapOf<String, String>()
    private var etag: String? = "\"v1\""
    private var redirect: String? = null
    private val http = OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build()
    private val client = WebDavSyncClient("https://dav.invalid/dav", "user", "dummy", http, strict = true)
    private val data = SettingsBackup(
        mapOf("themeMode" to "LIGHT", "sync_password_enc" to "excluded"),
        mapOf("pressureSmoothing" to .9f), """[{"id":"1","name":"Local","colors":["#abcdef"]}]""", "red", "[]",
    )

    private fun respond(request: Request): Response {
        val path = request.url.encodedPath.removePrefix("/dav/").trimEnd('/')
        requests += "${request.method} $path"
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("DAV")
        fun reply(status: Int, body: String = "") = response.code(status).body(body.toResponseBody()).build()
        redirect?.let { response.header("Location", it); return reply(307) }
        return when (request.method) {
            "GET" -> {
                etag?.let { response.header("ETag", it) }
                files[path]?.let { reply(200, it) } ?: reply(404)
            }
            "PROPFIND" -> reply(207, """
                <d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/$path/</d:href>
                <d:propstat><d:status>HTTP/1.1 200 OK</d:status>
                <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                </d:propstat></d:response></d:multistatus>
            """.trimIndent())
            "PUT" -> {
                if (path in files) {
                    if (request.header("If-Match") != etag) return reply(412)
                } else assertEquals("*", request.header("If-None-Match"))
                val bytes = Buffer()
                assertNotNull(request.body).writeTo(bytes)
                files[path] = bytes.readUtf8()
                reply(201)
            }
            else -> fail("Unexpected DAV operation")
        }
    }

    @Test fun prepareIsReadOnlyAndTheUploadUsesOnlyExplicitCategories() {
        assertTrue(requests.isEmpty())
        assertFails { client.prepareSettings(data, emptySet(), UPLOAD) }
        assertTrue(requests.isEmpty())
        val plan = client.prepareSettings(data, setOf(PALETTES), UPLOAD)
        assertEquals(listOf("GET config/palettes.json"), requests)
        assertNull(plan.incoming)
        assertTrue(files.isEmpty())
        plan.upload()
        assertEquals(setOf("config/palettes.json"), files.keys)
        val before = files.toMap()
        val restore = client.prepareSettings(data, setOf(PALETTES), RESTORE)
        assertEquals(0, restore.writes)
        val restored = assertNotNull(restore.incoming)
        assertEquals(data.palettes, restored.palettes)
        assertTrue(restored.settings.isEmpty())
        assertEquals(before, files)
    }

    @Test fun concurrentServerChangeRejectsOverwriteAndKeepsUnrelatedAndroidKeys() {
        val path = SettingsSyncPaths.PREFERENCES
        val original = """{"androidOnly":{"t":"bool","v":true},"themeMode":{"t":"str","v":"DARK"}}"""
        files[path] = original
        val plan = client.prepareSettings(data, setOf(SETTINGS_LAYOUT), UPLOAD)
        assertEquals(1, plan.replacements)
        etag = "\"v2\""
        assertFailsWith<SyncException> { plan.upload() }
        assertEquals(original, files[path])
        etag = null
        assertFails { client.prepareSettings(data, setOf(SETTINGS_LAYOUT), UPLOAD) }
        etag = "W/\"v3\""
        assertFails { client.prepareSettings(data, setOf(SETTINGS_LAYOUT), UPLOAD) }
        etag = "\"v4\""
        client.prepareSettings(data, setOf(SETTINGS_LAYOUT), UPLOAD).upload()
        val saved = JSONObject(files.getValue(path))
        assertEquals("LIGHT", saved.getJSONObject("themeMode").getString("v"))
        assertTrue(saved.getJSONObject("androidOnly").getBoolean("v"))
        assertFalse(saved.has("sync_password_enc"))
        assertFalse(files.containsKey(SettingsSyncPaths.INPUT))
    }

    @Test fun twoWayKeepsRemoteSettingsAndMergesCollidingPaletteIds() {
        files[SettingsSyncPaths.PREFERENCES] = """{"themeMode":{"t":"str","v":"DARK"}}"""
        val colors = """[{"id":"1","name":"Other","colors":["#111111"]}]"""
        files[SettingsSyncPaths.PALETTES] = JSONObject().put("userPalettes", colors).toString()
        val plan = client.prepareSettings(data, setOf(SETTINGS_LAYOUT, PALETTES), TWO_WAY)
        assertEquals("DARK", plan.incoming?.settings?.get("themeMode"))
        plan.upload()
        val result = JSONObject(files.getValue(SettingsSyncPaths.PALETTES))
        val entries = SettingsBackup.array(result.getString("userPalettes"))
        assertEquals(2, entries.length())
        assertNotEquals(entries.getJSONObject(0).getString("id"), entries.getJSONObject(1).getString("id"))
        assertEquals(0, client.prepareSettings(data, setOf(PALETTES), TWO_WAY).writes)
    }

    @Test fun invalidCredentialsRedirectsOversizeXmlAndInvalidSnapshotsAreRejected() {
        for (url in listOf("http://dav.invalid", "https://x:y@dav.invalid", "https://dav.invalid/?query=x")) {
            assertFails { WebDavSyncClient.secure(url, "user", "dummy") }
        }
        assertFalse(SyncCredentials(password = "dummy").toString().contains("dummy"))
        assertFails { WebDavMultistatus.parse("<!DOCTYPE doc><doc/>") }
        assertFails { client.prepareSettings(data, setOf(PALETTES), RESTORE) }
        files[SettingsSyncPaths.PALETTES] = "x".repeat(MAX_MANIFEST_BYTES + 1)
        assertFails { client.prepareSettings(data, setOf(PALETTES), RESTORE) }
        files[SettingsSyncPaths.PALETTES] = "{bad"
        assertFails { client.prepareSettings(data, setOf(PALETTES), UPLOAD) }
        redirect = "https://elsewhere.invalid/collection"
        requests.clear()
        assertFailsWith<SyncException> { client.inFolder("") }
        assertEquals(1, requests.size)
    }
}
