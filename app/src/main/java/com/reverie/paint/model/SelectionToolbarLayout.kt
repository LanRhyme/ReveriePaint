/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Width is the space inside the floating panel, after both sets of padding. */
internal enum class SelectionToolbarLayout {
    FULL, COMPACT, MINIMAL;

    companion object {
        fun choose(available: Float, fullWidth: Float, hasToolOption: Boolean): SelectionToolbarLayout {
            if (available >= fullWidth) return FULL
            // Lasso type and wand properties each occupy one slot. Narrow layouts
            // keep the clipboard actions one menu away even when folded into More.
            val slots = if (hasToolOption) 6 else 5
            return if (available >= 44 * slots + 4 * (slots - 1)) COMPACT else MINIMAL
        }
    }
}
