// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

internal fun Color.paletteHex() = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

/** Palette entries and picker output are validated six-digit RGB values. */
internal fun paletteColor(hex: String) = Color(hex.removePrefix("#").toInt(16) or 0xFF000000.toInt())
