/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core.sync

import java.security.MessageDigest

internal object SyncFolder {
    /** Plain directory names relative to the configured DAV endpoint, never a second URL. */
    fun normalize(value: String): String? {
        if (value.any { it.isISOControl() || it == '\\' } || "://" in value) return null
        val parts = value.trim().split('/').filter { it.isNotEmpty() }
        for (part in parts) {
            val decoded = WebDavMultistatus.percentDecode(part)
            if (part.isBlank() || decoded == "." || decoded == ".." || '/' in decoded || '\\' in decoded) return null
        }
        return parts.joinToString("/")
    }

    /** A deletion is meaningful only for the account and folder that observed the original file. */
    fun manifestId(server: String, user: String, folder: String): String {
        val key = listOf(SyncCredentials.normalizeServerUrl(server), user, folder).joinToString("\u0000")
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
