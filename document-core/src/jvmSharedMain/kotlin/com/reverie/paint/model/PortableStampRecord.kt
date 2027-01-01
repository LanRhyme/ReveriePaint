// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.security.MessageDigest
import kotlin.io.encoding.Base64
import org.json.JSONObject

/**
 * Optional desktop stamp in a .revquill preset. Static primaries use v1, GIH primaries use v2.
 * Only a brush with an explicit composite or eraser default requires v3 (either kind of primary).
 * Other platforms can carry these settings while the preset and its assets are unchanged.
 */
data class PortableStampRecord(
    val name: String,
    val tip: String,
    val labels: Map<String, String>,
    val presetDigest: String,
    val settings: String,
) {
    val paths: Set<String> get() = labels.keys + "brushes/$tip"

    fun toJson() = JSONObject().put("version", version(tip, settings)).put("name", name).put("tip", tip)
        .put("labels", JSONObject(labels)).put("kpp_sha256", presetDigest).put("settings", settings)

    companion object {
        const val VERSION = 1
        private const val PIPE_VERSION = 2
        private const val COMPOSITE_VERSION = 3
        const val COMPOSITE_PREFIX = "RPT8."
        const val MAX_NAME_LENGTH = 80
        const val MAX_SETTING_CHARS = 16 * 1024
        const val MAX_PRESET_BYTES = 4 * 1024 * 1024
        private val digest = Regex("[a-f0-9]{64}")
        private val mainTip = Regex("""rp_b_[a-f0-9]{64}\.(png|gih)""")
        private val mask = Regex("""brushes/rp_b_[a-f0-9]{64}\.(png|gih)""")
        private val pattern = Regex("""patterns/rp_p_[a-f0-9]{64}\.png""")

        fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

        fun resourceKey(pattern: Boolean, digest: String, extension: String): String =
            (if (pattern) "rp_p_" else "rp_b_") + digest + "." + extension

        private fun version(tip: String, settings: String) = when {
            settings.startsWith(COMPOSITE_PREFIX) -> COMPOSITE_VERSION
            tip.endsWith(".gih") -> PIPE_VERSION
            else -> VERSION
        }

        fun supports(json: JSONObject) = json.opt("version") == version(
            json.opt("tip") as? String ?: "", json.opt("settings") as? String ?: "",
        )

        /** Rebuild from known fields only. Never forward arbitrary JSON or untrusted file names. */
        fun decode(json: JSONObject?): PortableStampRecord? {
            if (json == null || !supports(json)) return null
            val name = json.opt("name") as? String ?: return null
            val tip = json.opt("tip") as? String ?: return null
            val hash = json.opt("kpp_sha256") as? String ?: return null
            val settings = json.opt("settings") as? String ?: return null
            val labels = json.optJSONObject("labels") ?: return null
            if (name.length !in 1..MAX_NAME_LENGTH || name.trim() != name || name.any { it.isISOControl() }) return null
            if (!mainTip.matches(tip) || !digest.matches(hash) || labels.length() > 2) return null
            if (settings.length !in 1..MAX_SETTING_CHARS) return null
            val bytes = try {
                Base64.decode(settings.removePrefix(COMPOSITE_PREFIX))
            } catch (_: IllegalArgumentException) {
                return null
            }
            // Three floats and two booleans precede the optional preset body.
            if (bytes.size < 14 || bytes[12].toInt() !in 0..1 || bytes[13].toInt() !in 0..1) return null
            if ((bytes.size == 14) != (bytes[13].toInt() == 0)) return null
            if (settings.startsWith(COMPOSITE_PREFIX) && bytes[13].toInt() == 0) return null
            val names = linkedMapOf<String, String>()
            val folders = mutableSetOf<String>()
            for (path in labels.keys()) {
                if (!mask.matches(path) && !pattern.matches(path)) return null
                if (!folders.add(path.substringBefore('/'))) return null
                val label = labels.opt(path) as? String ?: return null
                if (label.length !in 1..48 || label.trim() != label) return null
                if (label.any { it.isISOControl() || it == '/' || it == '\\' }) return null
                names[path] = label
            }
            return PortableStampRecord(name, tip, names, hash, settings)
        }
    }
}
