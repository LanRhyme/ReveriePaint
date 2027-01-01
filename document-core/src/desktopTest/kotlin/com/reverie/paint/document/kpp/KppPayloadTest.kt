// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import kotlin.io.encoding.Base64
import kotlin.test.*

class KppPayloadTest {
    private val raster = PngChunks.encodeImage(1, 1, 0, byteArrayOf(127))
    private fun kpp(body: String) = KppHelper.replacePresetXml(raster, "<Preset>$body</Preset>")

    @Test fun utf8NamesAndPlainBase64AreReadAlongsideCdataWithoutDecodingThePreview() {
        val text = Base64.encode(raster).chunked(8).joinToString("\r\n ")
        val body = """
            <resources>
              <resource type="ignored" filename="blank"/>
              <resource type="brushes" filename="树's pen 🖌.png"><![CDATA[$text]]></resource>
              <resource TYPE='patterns' name='和紙.png'> $text </resource>
            </resources>
            <param name="note"><![CDATA[keep me]]></param>
        """.trimIndent()
        val preset = kpp(body)
        val payload = assertNotNull(KppPayload.read(preset))
        val entries = payload.resources()
        assertEquals(listOf("brushes", "patterns"), entries.map { it.folder })
        assertEquals(listOf("树's pen 🖌.png", "和紙.png"), entries.map { it.name })
        entries.forEach { assertContentEquals(raster, it.bytes) }
        assertEquals("<Preset>$body</Preset>", payload.xml(stripResources = false))
        assertTrue(payload.hasResources())
        assertFalse(payload.xml().contains(text))
        assertEquals("keep me", KppXml.get(payload.xml(), "note"))
        val stripped = KppHelper.stripKpp(preset)
        assertFalse(KppHelper.hasEmbeddedResources(stripped))
        assertSame(stripped, KppHelper.stripKpp(stripped))
        assertEquals(payload.xml(), KppHelper.readPresetXml(stripped))
    }

    @Test fun callerSelectsWhichResourcesToDecodeAndLimitsTheInflatedBytes() {
        val body = """
            <resource type="brushes" filename="ok.png">YQ==</resource>
            <resource type="brushes" filename="skip.png">A===</resource>
            <resource type="patterns" filename="broken">A===</resource>
            <resource type="gradients" name="unknown">AA==</resource>
            <resource type="brushes" name="empty"><![CDATA[]]></resource>
        """.trimIndent()
        val preset = kpp(body)
        val length = "<Preset>$body</Preset>".encodeToByteArray().size
        assertNull(KppPayload.read(preset, length - 1))
        val payload = assertNotNull(KppPayload.read(preset, length))
        val issues = mutableListOf<Pair<KppPayload.Issue, String>>()
        val selected = payload.resources(accept = { _, name -> name != "skip.png" }) { issue, _, name ->
            issues += issue to name
        }
        assertContentEquals(byteArrayOf(97), selected.single().bytes)
        assertEquals(
            listOf(KppPayload.Issue.INVALID_DATA to "broken", KppPayload.Issue.UNKNOWN_TYPE to "unknown"),
            issues,
        )
    }

    @Test fun skipsOversizedHeadersButLimitsTheTotalNumberOfImages() {
        val big = kpp("""<resource type="brushes" name="${"x".repeat(18_000)}">AQ==</resource>""")
        assertTrue(assertNotNull(KppPayload.read(big)).resources().isEmpty())
        val many = kpp("""<resource type="brushes" name="a">AQ==</resource>""".repeat(1025))
        assertFailsWith<IllegalArgumentException> { assertNotNull(KppPayload.read(many)).resources() }
    }
}
