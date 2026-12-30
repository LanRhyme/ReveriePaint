// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.community

import com.reverie.paint.document.ProjectFormatException
import com.reverie.paint.document.parseProjectJson
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException

private const val LATEST_RELEASE = "https://api.github.com/repos/LanRhyme/ReveriePaint/releases/latest"
private const val RELEASE_LIMIT = 512L * 1024

internal fun checkDesktopRelease(windows: Boolean, fetch: (String, Long) -> ByteArray?): DesktopRelease? {
    return try {
        val bytes = fetch(LATEST_RELEASE, RELEASE_LIMIT) ?: return null
        if (bytes.size > RELEASE_LIMIT) return null
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        if (!validReleaseLiterals(text)) return null
        // This parser bounds nesting before org.json recurses and rejects trailing data.
        parseProjectJson(text).desktopRelease(windows)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: ProjectFormatException) {
        null
    } catch (_: JSONException) {
        null
    }
}

// org.json accepts unquoted tags and case-insensitive flags such as FALSE. Check literal tokens
// before type information is lost, while leaving string escapes and structure to the shared parser.
private val literal = Regex("""true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?""")

private fun validReleaseLiterals(text: String): Boolean {
    val tokens = JSONTokener(text)
    var previous = ' '
    while (tokens.more()) {
        val c = tokens.next()
        when (c) {
            ' ', '\n', '\r', '\t' -> continue
            '"' -> tokens.nextString(c)
            '[', '{' -> Unit
            ']', '}' -> if (previous == ',') return false
            ':' -> if (previous != '"') return false
            ',' -> if (previous == '[' || previous == ',') return false
            else -> {
                tokens.back()
                val word = tokens.nextTo(",]} \t\r\n")
                if (word.length > 64 || !literal.matches(word)) return false
            }
        }
        previous = c
    }
    return true
}

private fun JSONObject.desktopRelease(windows: Boolean): DesktopRelease? {
    val tag = opt("tag_name") as? String ?: return null
    val draft = opt("draft") as? Boolean ?: return null
    val prerelease = opt("prerelease") as? Boolean ?: return null
    if (!validDesktopTag(tag, draft, prerelease)) return null

    val platform = if (windows) "windows" else "linux"
    val expected = "ReveriePaint-$tag-$platform-x64-portable.zip"
    val assets = optJSONArray("assets") ?: return null
    var uploaded: Boolean? = null
    for (index in 0 until assets.length()) {
        val asset = assets.optJSONObject(index) ?: return null
        val name = asset.opt("name") as? String ?: return null
        if (name.isBlank() || name.any { it.isISOControl() }) return null
        val size = asset.opt("size") as? Number ?: return null
        if (size !is Int && size !is Long) return null
        val state = asset.opt("state") as? String ?: return null
        if (state != "uploaded" && state != "starter") return null
        val ready = state == "uploaded"
        if (size.toLong() < 0 || ready && size.toLong() == 0L) return null
        if (name == expected) {
            if (uploaded != null) return null
            uploaded = ready
        }
    }
    return DesktopRelease(tag, available = uploaded == true)
}
