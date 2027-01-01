// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.security.MessageDigest
import kotlin.io.encoding.Base64
import org.json.JSONObject

/**
 * Optional desktop stamp in a .revquill preset. Static primaries use v1, GIH primaries use v2.
 * Brushes with a special composite, eraser default or diameter over 512 px require v3, pressure curves v4.
 * Wet controls use v5, tilt v6, and stroke dynamics v7. Other platforms can carry these settings while
 * the preset and its assets are unchanged.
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
        private const val EXTENDED_VERSION = 3
        private const val CURVE_VERSION = 4
        private const val SMUDGE_VERSION = 5
        private const val TILT_VERSION = 6
        private const val MOTION_VERSION = 7
        private const val TANGENT_VERSION = 8
        private const val SKETCH_VERSION = 9
        private const val HATCH_VERSION = 10
        private const val CURVE_BRUSH_VERSION = 11
        const val EXTENDED_PREFIX = "RPT8."
        const val CURVE_PREFIX = "RPT9."
        const val SMUDGE_PREFIX = "RPT11."
        const val TILT_PREFIX = "RPT12."
        const val MOTION_PREFIX = "RPT13."
        const val TANGENT_PREFIX = "RPT14."
        const val SKETCH_PREFIX = "RPT15."
        const val HATCH_PREFIX = "RPT16."
        const val CURVE_BRUSH_PREFIX = "RPT17."
        const val MAX_NAME_LENGTH = 80
        const val MAX_SETTING_CHARS = 16 * 1024
        // 25 motion curves of 64 points plus the original pressure, tilt and input settings.
        fun settingLimit(text: String) = if (version("", text) >= MOTION_VERSION) 40 * 1024 else MAX_SETTING_CHARS

        const val MAX_PRESET_BYTES = 4 * 1024 * 1024
        private val digest = Regex("[a-f0-9]{64}")
        private val mainTip = Regex("""rp_b_[a-f0-9]{64}\.(png|gih)""")
        private val mask = Regex("""brushes/rp_b_[a-f0-9]{64}\.(png|gih)""")
        private val pattern = Regex("""patterns/rp_p_[a-f0-9]{64}\.png""")

        fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

        fun resourceKey(pattern: Boolean, digest: String, extension: String): String =
            (if (pattern) "rp_p_" else "rp_b_") + digest + "." + extension

        private fun version(tip: String, settings: String) = when {
            settings.startsWith(CURVE_BRUSH_PREFIX) -> CURVE_BRUSH_VERSION
            settings.startsWith(HATCH_PREFIX) -> HATCH_VERSION
            settings.startsWith(SKETCH_PREFIX) -> SKETCH_VERSION
            settings.startsWith(TANGENT_PREFIX) -> TANGENT_VERSION
            settings.startsWith(MOTION_PREFIX) -> MOTION_VERSION
            settings.startsWith(TILT_PREFIX) -> TILT_VERSION
            settings.startsWith(SMUDGE_PREFIX) -> SMUDGE_VERSION
            settings.startsWith(CURVE_PREFIX) -> CURVE_VERSION
            settings.startsWith(EXTENDED_PREFIX) -> EXTENDED_VERSION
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
            if (settings.length !in 1..settingLimit(settings)) return null
            val extended = version(tip, settings) >= EXTENDED_VERSION
            val bytes = try {
                Base64.decode(if (extended) settings.substringAfter('.') else settings)
            } catch (_: IllegalArgumentException) {
                return null
            }
            // Three floats and two booleans precede the optional preset body.
            if (bytes.size < 14 || bytes[12].toInt() !in 0..1 || bytes[13].toInt() !in 0..1) return null
            if ((bytes.size == 14) != (bytes[13].toInt() == 0)) return null
            if (extended && bytes[13].toInt() == 0) return null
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
