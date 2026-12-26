// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI

/** Only project-level numbers that survive raster edits. Never copy identities or host paths. */
data class RasterMetadata(
    val dpi: Int? = null,
    val createdTime: Long? = null,
    val strokeCount: Int? = null,
    val elapsedSeconds: Long? = null,
) {
    init {
        require(dpi == null || dpi in MIN_CANVAS_DPI..MAX_CANVAS_DPI)
        require(createdTime == null || createdTime > 0)
        require(strokeCount == null || strokeCount >= 0)
        require(elapsedSeconds == null || elapsedSeconds >= 0L)
    }
}
