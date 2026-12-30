// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.roundToInt

/** Destination before clipping. Negative origins place pixels outside the canvas. */
data class ImageLayerPlacement(val x: Int, val y: Int, val targetW: Int, val targetH: Int)

/**
 * Never enlarge a small image or resample an exact canvas match. [maxRatio] allows the
 * host to reserve a margin. Original-size imports keep the same center when cropped.
 */
fun imageLayerPlacement(
    docW: Int,
    docH: Int,
    imgW: Int,
    imgH: Int,
    fit: Boolean = true,
    maxRatio: Float = 1f,
): ImageLayerPlacement {
    if (docW <= 0 || docH <= 0 || imgW <= 0 || imgH <= 0) {
        return ImageLayerPlacement(0, 0, imgW.coerceAtLeast(1), imgH.coerceAtLeast(1))
    }
    if (imgW == docW && imgH == docH) return ImageLayerPlacement(0, 0, imgW, imgH)
    val scale = if (fit) minOf(1.0, docW * maxRatio.toDouble() / imgW, docH * maxRatio.toDouble() / imgH) else 1.0
    val w = (imgW * scale).roundToInt().coerceAtLeast(1)
    val h = (imgH * scale).roundToInt().coerceAtLeast(1)
    return ImageLayerPlacement((docW - w) / 2, (docH - h) / 2, w, h)
}
