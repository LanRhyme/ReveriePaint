/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

sealed class CustomToolIcon {
    data class Text(val glyph: String) : CustomToolIcon()
    data class Builtin(val iconKey: String) : CustomToolIcon()
    data class Image(val fileName: String, val tintWithTheme: Boolean = false) : CustomToolIcon()
}
