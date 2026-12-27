/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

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
