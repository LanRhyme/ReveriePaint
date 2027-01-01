// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.PenTilt

/** Reused alongside each XYZ batch. Index zero begins a fresh batch, including after a pooled stroke. */
internal class StrokeTilts {
    private val values = FloatArray(Core.MAX_BATCH * 3)
    private var active = false
    val input: FloatArray? get() = if (active) values else null

    operator fun set(index: Int, tilt: PenTilt) {
        if (index == 0) active = false
        if (tilt != PenTilt.Upright) active = true
        values[index * 2] = tilt.x
        values[index * 2 + 1] = tilt.y
        values[ROTATION_OFFSET + index] = tilt.rotation
    }

    companion object {
        private const val ROTATION_OFFSET = Core.MAX_BATCH * 2

        fun read(values: FloatArray?, index: Int): PenTilt {
            if (values == null) return PenTilt.Upright
            val rotation = if (values.size >= Core.MAX_BATCH * 3) values[ROTATION_OFFSET + index] else 0f
            return PenTilt.of(values[index * 2], values[index * 2 + 1], rotation)
        }
    }
}
