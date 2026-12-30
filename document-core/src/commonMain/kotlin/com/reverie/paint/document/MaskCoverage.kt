// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** Convert straight 8-bit RGBA to A8, rounding before alpha as in PixelAlpha::maskValueFromQColor. */
fun maskCoverage(red: Int, green: Int, blue: Int, alpha: Int): Int {
    val gray = (red * 30 + green * 59 + blue * 11 + 50) / 100
    return (gray * alpha + 127) / 255
}
