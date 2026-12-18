/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Document pixels, matching applySelectionModifierPipeline in ReverieCoreInternal.h. */
internal val SELECTION_SMOOTH_RANGE = 0..32

/** Native smoothSelection is an opening. Follow with a closing of the same
 * radius to round concave edges as well, without feathering the selection. */
internal inline fun smoothSelectionEdges(
    radius: Int,
    open: (Int) -> Unit,
    grow: (Int) -> Unit,
    shrink: (Int) -> Unit,
) {
    open(radius)
    grow(radius)
    shrink(radius)
}
