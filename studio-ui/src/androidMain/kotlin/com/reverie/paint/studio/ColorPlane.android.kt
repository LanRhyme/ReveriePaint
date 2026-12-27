// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal actual fun planeImage(side: Int, argb: IntArray, transparent: Boolean): ImageBitmap =
    Bitmap.createBitmap(argb, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
