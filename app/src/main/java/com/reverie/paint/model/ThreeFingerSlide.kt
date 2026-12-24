/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.abs

/** One slide owns one adjustment until the first contact is lost. */
internal class ThreeFingerSlide {
    enum class Adjustment { SIZE, OPACITY, LIQUIFY_SIZE }

    var adjustment: Adjustment? = null
        private set
    val active: Boolean get() = adjustment != null
    private var previewRevision = -1L

    fun begin(dx: Float, dy: Float, liquify: Boolean) {
        previewRevision = -1L
        adjustment = when {
            abs(dx) >= abs(dy) -> Adjustment.OPACITY
            liquify -> Adjustment.LIQUIFY_SIZE
            else -> Adjustment.SIZE
        }
    }

    fun published(revision: Long) {
        previewRevision = revision
    }

    fun ownsPreview(revision: Long): Boolean = active && previewRevision != -1L && previewRevision == revision

    /** A newer slider or shortcut preview must survive the end of this gesture. */
    fun finish(revision: Long): Boolean {
        val release = ownsPreview(revision)
        adjustment = null
        previewRevision = -1L
        return release
    }
}
