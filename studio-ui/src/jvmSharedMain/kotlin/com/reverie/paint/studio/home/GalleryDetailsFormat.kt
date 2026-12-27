// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal actual fun galleryDate(timestamp: Long, compact: Boolean): String = if (timestamp > 0) {
    SimpleDateFormat(if (compact) "MM/dd" else "yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
} else "—"

internal actual fun galleryFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.getDefault(), "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.getDefault(), "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.getDefault(), "%.1f KB", kb)
        else -> "$bytes B"
    }
}
