// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Fallback after the canvas has dismissed editors, panels and non-brush tools. */
enum class BackKeyAction(
    val id: String,
) {
    NONE("none"),
    OPEN_SETTINGS("open_settings"),
    EXIT("exit"),
    ;

    companion object {
        fun fromId(id: String?): BackKeyAction = entries.find { it.id == id } ?: NONE
    }
}
