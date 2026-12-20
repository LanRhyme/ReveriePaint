/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.telemetry

/** Group by the blocked main thread. Exclude other threads, addresses, wait durations and line numbers. */
internal object AnrAnchor {
    private val nativeFrame = Regex("""\b(lib(?:reverie|krita|Qt6)[\w.-]*\.so)\s+\(([\w:~]+)""")
    private val stall = Regex("""stall:(?:\d+ms:)?([\w$]+(?:\.[\w$]+)+)""")

    fun of(trace: String, crumbs: List<TelemetryPayload.TelemetryCrumb>): String {
        val lines = trace.lineSequence().map { it.trim() }
        val main = lines.dropWhile { !it.startsWith("\"main\"") }.drop(1)
            .takeWhile { !it.startsWith('"') && !it.startsWith("-----") }
            .toList()
        // Also accept bare single-thread traces. Never use an unrelated named worker as the main thread.
        val frames = if (main.isNotEmpty()) main.asSequence() else lines.takeWhile { !it.startsWith('"') }
        val java = frames.filter { it.startsWith("at ") }.map { it.removePrefix("at ").substringBefore('(') }
        val app = java.filter { it.startsWith("com.reverie.") }.take(3).joinToString(";")
        if (app.isNotEmpty()) return app

        val blocked = crumbs.lastOrNull { it.c == "MainThread" }?.e?.let { stall.matchEntire(it) }
        if (blocked != null) return "stall:" + blocked.groupValues[1]

        val symbol = frames.filter { it.startsWith("native:") || it.startsWith("#") }
            .mapNotNull { nativeFrame.find(it) }.firstOrNull()
        if (symbol != null) return "native:" + symbol.groupValues[1] + ":" + symbol.groupValues[2]

        return when {
            "failed to read status response from tombstoned" in trace -> "tombstoned_failure"
            "does not have a focused window" in trace -> "no_focused_window"
            else -> java.firstOrNull()?.let { "system:$it" } ?: "unknown"
        }
    }
}
