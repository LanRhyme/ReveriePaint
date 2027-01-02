// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.replay

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/** 滑杆保留帧之间的落点。只有取图、逐帧和播放才需要把位置换成帧号。 */
internal class ReplayPlayhead {
    private var position by mutableDoubleStateOf(0.0)
    private val nearestFrame by derivedStateOf { position.roundToInt() }

    var frame: Int
        get() = nearestFrame
        set(value) {
            position = value.coerceAtLeast(0).toDouble()
        }

    fun seek(fraction: Float, frameCount: Int) {
        position = if (frameCount > 1 && fraction.isFinite()) {
            fraction.coerceIn(0f, 1f).toDouble() * (frameCount - 1)
        } else 0.0
    }

    fun advanceBy(steps: Int, frameCount: Int, looping: Boolean) {
        if (frameCount <= 1) {
            frame = 0
            return
        }
        if (steps <= 0) return
        // 走过末帧才循环，高倍速时保留跨过起点的余量。
        val next = frame.toLong() + steps
        frame = if (looping) (next % frameCount).toInt() else next.coerceAtMost(frameCount - 1L).toInt()
    }

    fun progress(frameCount: Int): Float =
        if (frameCount > 1) (position / (frameCount - 1)).toFloat().coerceIn(0f, 1f) else 0f

    fun atEnd(frameCount: Int): Boolean = frameCount <= 1 || position >= frameCount - 1
}
