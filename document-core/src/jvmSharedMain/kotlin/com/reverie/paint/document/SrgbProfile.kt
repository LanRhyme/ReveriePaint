// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.nio.ByteBuffer

internal val supportedSrgbProfiles = setOf("sRGB built-in", "sRGB built-in - (lcms internal)", "sRGB-elle-V2-srgbtrc.icc")
internal const val MAX_SRGB_PROFILE_BYTES = 256 * 1024

/** KRA and PSD accept known sRGB descriptions without loading untrusted ICC data into a native engine. */
internal fun checkSrgbProfile(data: ByteArray) {
    val fields = ByteBuffer.wrap(data)
    valid(data.size >= 132 && fields.int == data.size && data.decodeToString(36, 40) == "acsp")
    supported(data.decodeToString(16, 20) == "RGB ")
    val count = fields.getInt(128)
    valid(count in 1..(data.size - 132) / 12)
    val description = (0 until count).asSequence().map { 132 + it * 12 }.singleOrNull {
        data.decodeToString(it, it + 4) == "desc"
    } ?: fail(ProjectIssue.FEATURES)
    val start = fields.getInt(description + 4)
    val size = fields.getInt(description + 8)
    valid(start in 132..data.size && size in 12..(data.size - start))
    val text = when (data.decodeToString(start, start + 4)) {
        "desc" -> {
            val length = fields.getInt(start + 8)
            valid(length in 1..(size - 12))
            data.decodeToString(start + 12, start + 12 + length)
        }
        "mluc" -> {
            valid(size >= 28 && fields.getInt(start + 8) > 0 && fields.getInt(start + 12) == 12)
            val length = fields.getInt(start + 20)
            val offset = fields.getInt(start + 24)
            valid(offset in 28..size && length in 2..(size - offset) && length % 2 == 0)
            String(data, start + offset, length, Charsets.UTF_16BE)
        }
        else -> fail(ProjectIssue.FEATURES)
    }
    supported(text.trimEnd('\u0000') in supportedSrgbProfiles)
}
