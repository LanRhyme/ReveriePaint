// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.kpp

import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64

/**
 * One inflated KPP preset. A preset may have several megabytes of Base64 for a few kilobytes of
 * settings. Keep the payload in bytes and only decode images if a caller requests them.
 */
class KppPayload private constructor(private val bytes: ByteArray) {
    val inflatedBytes: Int get() = bytes.size

    class Resource(val folder: String, val name: String, val bytes: ByteArray)
    enum class Issue { UNKNOWN_TYPE, INVALID_DATA }

    companion object {
        private val OPEN = "<resource".encodeToByteArray()
        private val CLOSE = "</resource>".encodeToByteArray()
        private val START_CDATA = "<![CDATA[".encodeToByteArray()
        private val END_CDATA = "]]>".encodeToByteArray()
        private val ATTRIBUTE = Regex(
            """\s(type|filename|name)\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE,
        )
        private const val MAX_TAG_BYTES = 16 * 1024
        private const val MAX_RESOURCES = 1024

        fun read(kpp: ByteArray, maxBytes: Int = Int.MAX_VALUE): KppPayload? =
            PngChunks.readText(kpp, "preset", maxBytes)?.let(::KppPayload)
    }

    fun hasResources(): Boolean {
        forEachBody { _, _, _, _ -> return true }
        return false
    }

    /** Keep resource elements and CDATA delimiters so the original references remain available. */
    fun xml(stripResources: Boolean = true): String {
        if (!stripResources) return bytes.decodeToString()
        var copied = 0
        var out: ByteArrayOutputStream? = null
        forEachBody { _, _, start, end ->
            val buffer = out ?: ByteArrayOutputStream(minOf(bytes.size, 64 * 1024)).also { out = it }
            buffer.write(bytes, copied, start - copied)
            copied = end
        }
        val buffer = out ?: return bytes.decodeToString()
        buffer.write(bytes, copied, bytes.size - copied)
        return buffer.toString("UTF-8")
    }

    fun resources(
        accept: (String, String) -> Boolean = { _, _ -> true },
        onIssue: (Issue, String, String) -> Unit = { _, _, _ -> },
    ): List<Resource> {
        val result = mutableListOf<Resource>()
        var count = 0
        forEachBody { header, tagEnd, start, end ->
            require(++count <= MAX_RESOURCES) { "Too many embedded brush resources" }
            if (tagEnd - header > MAX_TAG_BYTES) return@forEachBody
            val attrs = bytes.decodeToString(header, tagEnd)
            var folder = ""
            var name = ""
            var fallback = ""
            for (match in ATTRIBUTE.findAll(attrs)) {
                val value = (match.groups[2] ?: match.groups[3])?.value?.trim().orEmpty()
                when (match.groupValues[1].lowercase()) {
                    "type" -> folder = value
                    "filename" -> name = value
                    "name" -> fallback = value
                }
            }
            if (name.isBlank()) name = fallback
            if (name.isBlank() || name.any { it.isISOControl() }) return@forEachBody
            if (folder != "brushes" && folder != "patterns") {
                onIssue(Issue.UNKNOWN_TYPE, folder, name)
                return@forEachBody
            }
            if (!accept(folder, name)) return@forEachBody
            val decoded = try {
                Base64.Mime.decode(bytes, start, end)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (decoded == null || decoded.isEmpty()) onIssue(Issue.INVALID_DATA, folder, name)
            else result += Resource(folder, name, decoded)
        }
        return result
    }

    /** Scan only direct byte ranges. Never run a regex over the full XML or an image payload. */
    private inline fun forEachBody(visit: (Int, Int, Int, Int) -> Unit) {
        var cursor = 0
        while (true) {
            val tag = find(OPEN, cursor)
            if (tag < 0) return
            cursor = tag + OPEN.size
            if (cursor == bytes.size || !space(cursor) && bytes[cursor] != '>'.code.toByte()) continue
            var tagEnd = cursor
            while (tagEnd < bytes.size && bytes[tagEnd] != '>'.code.toByte()) tagEnd++
            if (tagEnd == bytes.size) return
            cursor = tagEnd + 1
            if (bytes[tagEnd - 1] == '/'.code.toByte()) continue
            val close = find(CLOSE, cursor)
            if (close < 0) return
            var start = cursor
            var end = close
            cursor = close + CLOSE.size
            while (start < end && space(start)) start++
            while (end > start && space(end - 1)) end--
            if (end - start >= START_CDATA.size + END_CDATA.size &&
                matches(START_CDATA, start) && matches(END_CDATA, end - END_CDATA.size)
            ) {
                start += START_CDATA.size
                end -= END_CDATA.size
            }
            if (end > start) visit(tag, tagEnd, start, end)
        }
    }

    private fun space(index: Int) = when (bytes[index].toInt()) {
        0x20, 0x09, 0x0a, 0x0d -> true
        else -> false
    }

    private fun matches(token: ByteArray, offset: Int): Boolean {
        for (i in token.indices) if (bytes[offset + i] != token[i]) return false
        return true
    }

    private fun find(token: ByteArray, start: Int): Int {
        for (i in start..bytes.size - token.size) if (bytes[i] == token[0] && matches(token, i)) return i
        return -1
    }
}
