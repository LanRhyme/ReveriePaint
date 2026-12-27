/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.model.sync.SyncException
import com.reverie.paint.model.sync.SyncFolder
import com.reverie.paint.model.sync.WebDavMultistatus
import com.reverie.paint.model.sync.WebDavSyncClient
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncFolderTest {
    @Test
    fun `accepts plain nested names and preserves the legacy root`() {
        assertEquals("", SyncFolder.normalize(" / "))
        assertEquals("图集/A B", SyncFolder.normalize("/图集//A B/"))
        for (bad in listOf("..", "a/./x", "a/../x", "a/%2E%2e/x", "a%2fb", "a\\b", "https://other", "a\nb")) {
            assertNull(bad, SyncFolder.normalize(bad))
        }
    }

    @Test
    fun `sync history belongs to one server account and folder`() {
        val base = SyncFolder.manifestId("example.com/dav", "user", "")
        assertEquals(base, SyncFolder.manifestId("https://example.com/dav/", "user", ""))
        val ids = setOf(
            base,
            SyncFolder.manifestId("example.com/dav", "user", "one"),
            SyncFolder.manifestId("example.com/dav", "user", "two"),
            SyncFolder.manifestId("example.com/dav", "other", ""),
            SyncFolder.manifestId("example.com/dav2", "user", ""),
        )
        assertEquals(5, ids.size)
        assertTrue(ids.all { it.matches(Regex("[a-f0-9]{64}")) })
    }

    @Test
    fun `listing a folder ignores siblings sharing its prefix`() {
        assertNull(WebDavMultistatus.relativePathFromHref("/dav/Art2/foo.revp", "/dav/Art"))
        assertEquals("foo.revp", WebDavMultistatus.relativePathFromHref("/dav/Art/foo.revp", "/dav/Art"))
    }

    private val requests = mutableListOf<String>()
    private val folders = mutableSetOf("/dav")

    private fun client(): WebDavSyncClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath.trimEnd('/')
            requests.add("${request.method} $path")
            val status = when (request.method) {
                "MKCOL" -> if (path.substringBeforeLast('/') in folders && folders.add(path)) 201 else 409
                "PROPFIND" -> if (path in folders || path == "/dav/file") 207 else 404
                else -> 200
            }
            val type = if (path in folders) "<d:collection/>" else ""
            val xml = """
                <d:multistatus xmlns:d="DAV:">
                  <d:response><d:href>$path/</d:href><d:propstat>
                    <d:prop><d:resourcetype>$type</d:resourcetype></d:prop>
                    <d:status>HTTP/1.1 200 OK</d:status>
                  </d:propstat></d:response>
                </d:multistatus>
            """.trimIndent()
            Response.Builder().request(request).code(status).protocol(Protocol.HTTP_1_1)
                .message("test").body(xml.toResponseBody()).build()
        }.build()
        return WebDavSyncClient("https://example.com/dav/", "user", "pass", http)
    }

    @Test
    fun `creates missing ancestors then confines files config and deletions to the selected directory`() {
        val scoped = client().inFolder("图/A #1", create = true)
        val base = "/dav/%E5%9B%BE/A%20%231"
        assertEquals(listOf("MKCOL /dav/%E5%9B%BE", "MKCOL $base"), requests.filter { it.startsWith("MKCOL") })
        requests.clear()
        scoped.list("")
        scoped.putText("config/preferences.json", "{}")
        scoped.delete("draft.revp")
        assertEquals(listOf("PROPFIND $base", "PUT $base/config/preferences.json", "DELETE $base/draft.revp"), requests)
    }

    @Test
    fun `testing missing directories and selecting an existing file never fall back or create files`() {
        val client = client()
        for (path in listOf("missing", "file")) {
            try {
                client.inFolder(path, create = path == "file")
                fail("Invalid directory accepted")
            } catch (e: SyncException) {
                assertEquals(if (path == "file") SyncException.Kind.PROTOCOL else SyncException.Kind.NOT_FOUND, e.kind)
            }
        }
        assertFalse(requests.any { it.startsWith("MKCOL") })
        requests.clear()
        client.inFolder("").putText("a.txt", "test")
        assertEquals(listOf("PROPFIND /dav", "PUT /dav/a.txt"), requests)
    }
}
