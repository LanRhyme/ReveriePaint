/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import java.util.ArrayDeque

/** Bounded tail for logcat -v time. Fold adjacent repeats before applying the line limit. */
internal object LogcatTail {
    private val header = Regex(
        """^((?:\d{4}-)?\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+)\s+[A-Z]/.*?\(\s*(\d+)\):""",
    )

    fun collect(lines: Sequence<String>, maxLines: Int, filterPid: Int? = null): List<String> {
        if (maxLines <= 0) return emptyList()
        val tail = ArrayDeque<String>()
        var first: String? = null
        var previous: String? = null
        var repeated = 0
        var end = ""

        fun flush() {
            val line = first ?: return
            if (tail.size == maxLines) tail.removeFirst()
            tail.addLast(if (repeated == 0) line else "$line [repeated $repeated more times until $end]")
        }

        for (line in lines) {
            val match = header.find(line)
            // Older logcat versions lack --pid. Never use a substring match against the message.
            if (filterPid != null && match?.groupValues?.get(2)?.toIntOrNull() != filterPid) continue
            if (line.contains("ReverieBrush") && line.contains("materialize")) continue
            val time = match?.groupValues?.get(1)
            val body = time?.let { line.substring(it.length) }
            if (body != null && body == previous) {
                repeated++
                end = time.orEmpty()
            } else {
                flush()
                first = line
                previous = body
                repeated = 0
            }
        }
        flush()
        return tail.toList()
    }
}
