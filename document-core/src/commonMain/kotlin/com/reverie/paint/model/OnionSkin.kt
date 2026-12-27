// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.pow
import kotlin.math.roundToInt

const val ONION_PAST_RGB = 0xE0555A
const val ONION_FUTURE_RGB = 0x4E9E6A

enum class OnionDecayMode { LINEAR, SMOOTH, CONSTANT }

fun calcDecayOpacity(distance: Int, total: Int, maxOpacity: Int, mode: OnionDecayMode): Int {
    if (distance !in 1..total) return 0
    val factor = when (mode) {
        OnionDecayMode.LINEAR -> ((total - distance + 1).toFloat() / total).coerceAtLeast(.15f)
        OnionDecayMode.SMOOTH -> .62.pow((distance - 1).toDouble()).toFloat()
        OnionDecayMode.CONSTANT -> 1f
    }
    return (maxOpacity.coerceIn(0, 255) * factor).roundToInt()
}

/** Sorted key times or visible layer indices. Decay counts drawings, skipping holds and hidden layers. */
inline fun forEachOnionFrame(
    frames: List<Int>,
    current: Int,
    previous: Int,
    next: Int,
    opacity: Int,
    decay: OnionDecayMode,
    emit: (frame: Int, alpha: Int) -> Unit,
) {
    val position = frames.binarySearch(current)
    val before = if (position >= 0) position else position.inv()
    val after = if (position >= 0) position + 1 else before
    val left = previous.coerceIn(0, before)
    val right = next.coerceIn(0, frames.size - after)
    for (distance in left downTo 1) {
        emit(frames[before - distance], calcDecayOpacity(distance, left, opacity, decay))
    }
    for (distance in 1..right) {
        emit(frames[after + distance - 1], calcDecayOpacity(distance, right, opacity, decay))
    }
}
