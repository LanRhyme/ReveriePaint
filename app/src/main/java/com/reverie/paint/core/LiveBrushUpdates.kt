/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.core.brushstore.ControlId

/** Only consecutive UI edits may share a render-queue slot. A preset load or stroke seals that slot. */
internal class LiveBrushUpdates(private val apply: (ControlId, Double) -> Unit) {
    private class Batch {
        var size = Double.NaN
        var opacity = Double.NaN
        var flow = Double.NaN
    }

    @Volatile private var pending: Batch? = null

    fun seal() {
        if (pending != null) synchronized(this) { pending = null }
    }

    /** Returns one task for the first edit. The render thread takes ownership before entering JNI. */
    @Synchronized
    fun offer(id: ControlId, value: Double): (() -> Unit)? {
        if (!value.isFinite()) return null
        val batch = pending ?: Batch()
        when (id) {
            ControlId.SIZE -> batch.size = value
            ControlId.OPACITY -> batch.opacity = value
            ControlId.FLOW -> batch.flow = value
            else -> error("Unexpected live brush parameter: $id")
        }
        if (pending != null) return null
        pending = batch
        return {
            synchronized(this) {
                if (pending === batch) pending = null
            }
            if (batch.size.isFinite()) apply(ControlId.SIZE, batch.size)
            if (batch.opacity.isFinite()) apply(ControlId.OPACITY, batch.opacity)
            if (batch.flow.isFinite()) apply(ControlId.FLOW, batch.flow)
        }
    }
}
