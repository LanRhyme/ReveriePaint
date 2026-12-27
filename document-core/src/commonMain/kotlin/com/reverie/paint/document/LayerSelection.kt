// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** A right swipe includes the active layer when starting a batch. A lone active layer is normal selection. */
fun layerSelectionAfterSwipe(
    selected: Set<Int>, active: Int, swiped: Int, includeActive: Boolean,
): Set<Int> {
    if (swiped < 0) return selected
    val base = if (selected.isEmpty() && includeActive && active >= 0 && active != swiped) setOf(active) else selected
    val next = if (swiped in base) base - swiped else base + swiped
    return if (next.size == 1 && active in next) emptySet() else next
}
