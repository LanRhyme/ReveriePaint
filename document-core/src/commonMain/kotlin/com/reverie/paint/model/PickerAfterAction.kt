/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

enum class PickerAfterAction(val id: String) {
    CONTINUE("continue"),
    PREVIOUS("previous"),
    BRUSH("brush");

    /** A null target keeps the picker active. Cancellation only exits a temporary picker. */
    fun targetTool(previous: String, sampled: Boolean, temporary: Boolean): String? {
        if (!sampled && !temporary) return null
        if (sampled && this == CONTINUE) return null
        if (sampled && this == BRUSH) return "brush"
        return previous.takeUnless { it.isEmpty() || it == "picker" } ?: "brush"
    }

    companion object {
        fun fromId(id: String?): PickerAfterAction? = entries.firstOrNull { it.id == id }

        // Before a preference is chosen, preserve the original behaviour of each entry point.
        fun defaultFor(temporary: Boolean) = if (temporary) PREVIOUS else CONTINUE
    }
}
