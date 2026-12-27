// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

/** Width is the space inside the floating panel, after both sets of padding. */
internal enum class SelectionToolbarLayout {
    FULL, COMPACT, MINIMAL;

    // Mode, erase, deselect and either invert or More. Lasso and wand properties share one optional slot.
    fun slots(hasToolOption: Boolean, hasClipboard: Boolean): Int =
        4 + (if (hasToolOption) 1 else 0) + (if (hasClipboard && this != MINIMAL) 1 else 0)

    companion object {
        fun choose(
            available: Float,
            fullWidth: Float,
            hasToolOption: Boolean,
            hasClipboard: Boolean = true,
        ): SelectionToolbarLayout {
            if (available >= fullWidth) return FULL
            val slots = COMPACT.slots(hasToolOption, hasClipboard)
            return if (available >= 44 * slots + 4 * (slots - 1)) COMPACT else MINIMAL
        }
    }
}
