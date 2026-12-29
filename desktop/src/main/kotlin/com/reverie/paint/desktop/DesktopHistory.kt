// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.history.HistorySessionState
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioHistory
import kotlin.time.TimeSource

/** Runs on the EDT. Buttons and keys keep their queue order, a drag has only one step in flight. */
internal class DesktopHistory(
    private val model: StudioHistory,
    private val available: () -> Boolean,
    private val canShowBar: () -> Boolean,
    private val dispatch: (Step) -> Unit,
) {
    class Step(val session: HistorySessionState, val redo: Boolean, val scrub: Boolean)

    private val start = TimeSource.Monotonic.markNow()
    private val now get() = start.elapsedNow().inWholeMilliseconds
    private var queued = 0
    val pending get() = queued > 0 || model.session.busy

    /** The worker's immutable document is also the identity of the state the user agreed to clear. */
    class Snapshot(val document: StudioDocument, val undo: Int, val redo: Int)

    fun reset() {
        queued = 0
        model.reset()
    }

    fun request(redo: Boolean, fromPanel: Boolean) {
        if (!available()) return
        val session = model.session
        session.cancelTarget()
        if (canShowBar()) session.recordAction(now, fromPanel)
        queued++
        dispatch(Step(session, redo, scrub = false))
    }

    fun activity() = model.session.activity(now)

    fun scrubTo(target: Int) {
        if (!canShowBar() || !model.session.visible || !available()) return
        activity()
        model.session.dragTo(target)
        pump()
    }

    /** Counts come from the same worker snapshot as the rendered frame. Ignore replaced documents. */
    fun complete(step: Step, changed: Boolean, info: DocumentInfo) {
        val session = step.session
        if (session !== model.session) return
        if (!canShowBar()) session.hide()
        if (step.scrub) {
            session.finishOperation(changed, info.undoCount, info.redoCount, now)
        } else {
            queued--
            session.align(info.undoCount, info.redoCount, now)
        }
        if (changed) model.notifyAction(step.redo)
        pump()
    }

    private fun pump() {
        if (queued != 0) return
        val session = model.session
        val direction = session.nextStep()
        if (direction == 0) return
        if (!canShowBar() || !available()) {
            session.hide()
            return
        }
        session.beginOperation(direction)
        dispatch(Step(session, redo = direction > 0, scrub = true))
    }
}
