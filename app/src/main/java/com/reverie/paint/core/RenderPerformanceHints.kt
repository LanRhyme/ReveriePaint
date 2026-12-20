/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

/** Owned by one render thread. An unsupported device can return null without throwing. */
internal class RenderPerformanceHints(private val onFailure: (Throwable) -> Unit) : AutoCloseable {
    interface Session : AutoCloseable {
        fun reportActualWorkDuration(durationNanos: Long)
    }

    private var attempted = false
    private var session: Session? = null

    fun start(create: () -> Session?) {
        if (attempted) return
        // Android 12 sends a fresh Binder token on each attempt, even when creation fails.
        attempted = true
        try {
            session = create()
        } catch (t: Throwable) {
            onFailure(t)
        }
    }

    fun report(durationNanos: Long) {
        val active = session ?: return
        if (durationNanos <= 0L) return
        try {
            active.reportActualWorkDuration(durationNanos)
        } catch (t: Throwable) {
            close()
            onFailure(t)
        }
    }

    override fun close() {
        attempted = true
        val active = session ?: return
        session = null
        try {
            active.close()
        } catch (t: Throwable) {
            onFailure(t)
        }
    }
}
