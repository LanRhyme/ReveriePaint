// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import com.reverie.paint.model.PanelDefaults

/** Read attribution for inspection. Only an explicit host save may attach it to a new project. */
data class RasterMetadata(
    val dpi: Int? = null,
    val createdTime: Long? = null,
    val strokeCount: Int? = null,
    val elapsedSeconds: Long? = null,
    val author: AuthorProfile? = null,
    val pigmentMixing: Boolean? = null,
    val layerComps: LayerComps = LayerComps(),
    val panelDefaults: PanelDefaults? = null,
    /** Missing means legacy automatic folding. An empty list means the user expanded all panels. */
    val collapsedPanels: List<Long>? = null,
) {
    init {
        require(author == null || author.forExport() != null)
        require(dpi == null || dpi in MIN_CANVAS_DPI..MAX_CANVAS_DPI)
        require(createdTime == null || createdTime > 0)
        require(strokeCount == null || strokeCount >= 0)
        require(elapsedSeconds == null || elapsedSeconds >= 0L)
    }
}
