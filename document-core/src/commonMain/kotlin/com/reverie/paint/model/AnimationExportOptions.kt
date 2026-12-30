// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * Animation export settings shared by the file picker and encoder. The chosen destination supplies
 * the format. A null range keeps the playback interval. Explicit endpoints are inclusive and zero-based,
 * in source time (or forward layer order) before drawing cycles and the ping-pong return.
 */
data class AnimationExportOptions(
    val scale: Float = 1f,
    val range: IntRange? = null,
    val transparentBg: Boolean = false,
    val backgroundColor: Int? = null,
    val gifRepeatCount: Int? = null,
    val gifDither: Boolean = false,
    val webpLossless: Boolean = true,
    val webpQuality: Int = 80,
) {
    fun valid(): Boolean {
        if (scale !in .1f..1f || webpQuality !in 0..100 || gifRepeatCount != null && gifRepeatCount !in -1..65535) {
            return false
        }
        val times = range ?: return true
        return times.first >= 0 && times.last in times.first..AnimationCycleModel.MAX_TIME &&
            times.last - times.first < AnimationCycleModel.MAX_EXPOSURES
    }

    /** Both video containers use H.264 with complete 16-pixel blocks. */
    fun dimensions(width: Int, height: Int, format: String): Pair<Int, Int> =
        AnimationExportModel.exportDimensions(width, height, scale, rasterFormat(format))

    fun backgroundPlan(format: String): AnimationExportModel.BackgroundPlan =
        AnimationExportModel.resolveBackgroundPlan(rasterFormat(format), transparentBg, backgroundColor)

    private fun rasterFormat(format: String) = if (format.equals("mov", ignoreCase = true)) "mp4" else format

    companion object {
        /** Count the actual encoded frames after the user-selected sequence is fully expanded. */
        fun encodedFrameCount(format: String, exposures: Int, fps: Int): Int {
            require(exposures in 1..2 * AnimationCycleModel.MAX_EXPOSURES && fps in 1..240)
            return when {
                format.equals("gif", true) && fps > 30 -> ((exposures * 30 + fps / 2) / fps).coerceAtLeast(1)
                format.equals("mp4", true) && exposures < fps -> ((fps + exposures - 1) / exposures) * exposures
                else -> exposures
            }
        }

        /** The file writer also checks live heap availability and the encoded file size. */
        fun fitsPixelBudget(format: String, width: Int, height: Int, count: Int): Boolean {
            if (width < 1 || height < 1 || count < 1) return false
            if (format.equals("wav", true)) return true
            val limit = when (format.lowercase()) {
                "gif", "zip" -> 1L shl 27
                else -> 1L shl 30
            }
            return width.toLong() * height <= limit / count
        }
    }
}
