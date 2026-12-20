/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

/** Owned by one render thread. An unsupported device can return null without throwing. */
internal class RenderPerformanceHints(private val onFailure: (Throwable) -> Unit) : AutoCloseable {
    interface Session : AutoCloseable {
        fun reportActualWorkDuration(durationNanos: Long)
    }

    enum class Status { NOT_STARTED, STARTING, ACTIVE, UNAVAILABLE, INIT_FAILED, REPORT_FAILED, CLOSED }

    @Volatile
    var status = Status.NOT_STARTED
        private set
    private var session: Session? = null

    fun start(create: () -> Session?) {
        if (status != Status.NOT_STARTED) return
        // Android 12 sends a fresh Binder token on each attempt, even when creation fails.
        status = Status.STARTING
        try {
            session = create()
            status = if (session == null) Status.UNAVAILABLE else Status.ACTIVE
        } catch (t: Throwable) {
            status = Status.INIT_FAILED
            onFailure(t)
        }
    }

    fun report(durationNanos: Long) {
        val active = session ?: return
        if (durationNanos <= 0L) return
        try {
            active.reportActualWorkDuration(durationNanos)
        } catch (t: Throwable) {
            status = Status.REPORT_FAILED
            releaseSession()
            onFailure(t)
        }
    }

    override fun close() {
        status = Status.CLOSED
        releaseSession()
    }

    private fun releaseSession() {
        val active = session ?: return
        session = null
        try {
            active.close()
        } catch (t: Throwable) {
            onFailure(t)
        }
    }
}
