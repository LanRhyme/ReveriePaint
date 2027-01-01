/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.hypot

/** One per canvas. The Activity and the View can both receive the same hover sample. */
internal class HoverPrediction {
    private var timeMs = -1L
    private var rawX = 0f
    private var rawY = 0f
    var fromMouse = false
        private set
    var x = 0f
        private set
    var y = 0f
        private set

    fun reset() {
        timeMs = -1L
        fromMouse = false
    }

    fun update(
        px: Float,
        py: Float,
        eventTimeMs: Long,
        mouse: Boolean,
        enabled: Boolean,
        reportRateMs: Float,
        density: Float,
    ) {
        if (eventTimeMs == timeMs && px == rawX && py == rawY && mouse == fromMouse) return
        val dt = if (timeMs >= 0 && fromMouse == mouse) eventTimeMs - timeMs else 0L
        x = px
        y = py
        if (enabled && dt in 2L..100L) {
            val vx = (px - rawX) / dt
            val vy = (py - rawY) / dt
            val speed = hypot(vx, vy)
            if (speed > 0.05f) {
                val leadMs = minOf(reportRateMs.coerceIn(6f, 20f), 25f * density / speed)
                x += vx * leadMs
                y += vy * leadMs
            }
        }
        rawX = px
        rawY = py
        timeMs = eventTimeMs
        fromMouse = mouse
    }
}
