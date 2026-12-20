/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

internal object CanvasFit {
    private const val INSET_FACTOR = 0.88f

    /** The scale at zoom 1, or null until both the viewport and document are ready. */
    fun scale(viewW: Int, viewH: Int, docW: Int, docH: Int, toEdges: Boolean): Float? {
        if (viewW <= 0 || viewH <= 0 || docW <= 0 || docH <= 0) return null
        val fit = minOf(viewW.toFloat() / docW, viewH.toFloat() / docH)
        return if (toEdges) fit else fit * INSET_FACTOR
    }
}
