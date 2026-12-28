// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import java.util.Locale

actual fun quickSliderFixed(value: Double, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)
