// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.community

import java.io.IOException
import kotlin.test.*

class DesktopReleaseFeedTest {
    private val windows = "ReveriePaint-v2.0.0-windows-x64-portable.zip"
    private val linux = "ReveriePaint-v2.0.0-linux-x64-portable.zip"

    private fun asset(name: String) =
        """{"name":"$name","state":"uploaded","size":123,"browser_download_url":"file:///untrusted"}"""

    private fun release(assets: String = asset(windows)) = """
        {"tag_name":"v2.0.0","draft":false,"prerelease":false,"name":"Arbitrary title",
         "html_url":"https://example.invalid/unsafe","assets":[$assets]}
    """.trimIndent()

    private fun read(json: String, windows: Boolean = true) =
        checkDesktopRelease(windows) { _, _ -> json.encodeToByteArray() }

    @Test fun onlyTheFixedLatestEndpointIsReadAndOnlyTheCanonicalTagPageIsOffered() {
        val calls = mutableListOf<Pair<String, Long>>()
        val response = release(asset(linux) + "," + asset(windows))
        val result = checkDesktopRelease(true) { url, limit ->
            calls += url to limit
            response.encodeToByteArray()
        }
        assertEquals(listOf("https://api.github.com/repos/LanRhyme/ReveriePaint/releases/latest" to 524288L), calls)
        assertEquals("https://github.com/LanRhyme/ReveriePaint/releases/tag/v2.0.0", assertNotNull(result).url)
        assertEquals(result, read(response, windows = false))
    }

    @Test fun archivesMustMatchPlatformArchitectureAndTheExactPublishedTag() {
        assertEquals(DesktopRelease("v2.0.0", true), read(release()))
        assertEquals(DesktopRelease("v2.0.0", false), read(release(), windows = false))
        assertEquals(DesktopRelease("v2.0.0", true), read(release(asset(linux)), windows = false))
        val apk = release(asset("ReveriePaint-v1.17.2-arm64-v8a.apk")).replace("v2.0.0", "v1.17.2")
        assertEquals(DesktopRelease("v1.17.2", false), read(apk))
        assertEquals(DesktopRelease("v2.0.0", false), read(release("")))
        for (name in listOf(
            linux, windows.replace("v2", "2"), windows.replace("v2", "v3"),
            windows.replace("x64", "arm64"), windows + ".bak", "other/$windows",
        )) {
            assertEquals(DesktopRelease("v2.0.0", false), read(release(asset(name))), name)
        }
        val pending = release().replace("uploaded", "starter").replace("123", "0")
        assertEquals(DesktopRelease("v2.0.0", false), read(pending))
    }

    @Test fun aPreviewOrDraftIsNeverRecommendedEvenWithAnExactAssetMatch() {
        val json = release()
        for (tag in listOf("v2.0.0-Preview1", "v2.0.0-rc.1", "v2.0.0-test", "v2.0.0/other", "v2147483648.0.0")) {
            assertNull(read(json.replace("v2.0.0", tag)), tag)
        }
        for (flag in listOf("draft", "prerelease")) {
            for (value in listOf("true", "null", "\"false\"", "0", "{}", "[]")) {
                assertNull(read(json.replace("\"$flag\":false", "\"$flag\":$value")), "$flag=$value")
            }
        }
    }

    @Test fun absentFieldsTypeCoercionsTruncatedAssetsAndAmbiguousArchivesAreRejected() {
        val json = release()
        for (field in listOf("tag_name", "draft", "prerelease", "assets", "name", "state", "size")) {
            assertNull(read(json.replace("\"$field\":", "\"missing\":")), field)
        }
        for (size in listOf("null", "true", "\"123\"", "0", "-1", "1.5", "1e2", "9223372036854775808")) {
            assertNull(read(json.replace("123", size)), size)
        }
        assertEquals(DesktopRelease("v2.0.0", true), read(json.replace("123", "2147483648")))
        assertNull(read(json.replace("uploaded", "unknown")))
        assertNull(read(json.replace("\"$windows\"", "77")))
        assertNull(read(json.replace("\"v2.0.0\"", "2")))
        assertNull(read(json.replace("[" + asset(windows) + "]", "{}")))
        assertNull(read(release("null")))
        assertNull(read(release(asset(windows) + "," + asset(windows))))
    }

    @Test fun unquotedStringsAndNonstandardFlagsCannotPassThroughTheLenientJsonDecoder() {
        val json = release()
        for (value in listOf("v2.0.0", "tag_name", windows, "uploaded")) {
            assertNull(read(json.replace("\"$value\"", value)), value)
        }
        assertNull(read(json.replace("false", "FALSE")))
        assertNull(read(json.replace("123", "1".repeat(10_000))))
        assertNull(read(json.replace("\"uploaded\",", "\"uploaded\",,")))
        assertNull(read(json.replace("}]", "},]")))
        assertNull(read(json.replace("\"draft\":false", "\"draft\":true,\"draft\":false")))
        // The body may contain escaped quotes, newlines, emoji and arbitrary punctuation.
        val body = """中文 🖌\n\"draft\":true, \\path,[]{}FALSE"""
        assertNotNull(read(json.replace("Arbitrary title", body)))
    }

    @Test fun transportErrorsExcessBytesNestingAndMalformedUtf8AllFailClosed() {
        assertNull(checkDesktopRelease(true) { _, _ -> null })
        assertNull(checkDesktopRelease(true) { _, _ -> throw IOException("offline") })
        assertNull(checkDesktopRelease(true) { _, _ -> throw SecurityException("denied") })
        assertNull(checkDesktopRelease(true) { _, limit -> release().padEnd(limit.toInt() + 1).encodeToByteArray() })
        assertNull(checkDesktopRelease(true) { _, _ -> release().encodeToByteArray() + 0x80.toByte() })
        assertNull(read(release().dropLast(1)))
        assertNull(read(release() + "{}"))
        assertNull(read(release().replace("\"Arbitrary title\"", "[".repeat(1000) + "]".repeat(1000))))
    }
}
