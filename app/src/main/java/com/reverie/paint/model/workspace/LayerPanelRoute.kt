// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

/** The opening ID is a one-shot navigation request. The popup stays open until dismissed. */
internal sealed interface LayerPanelRoute {
    data object Closed : LayerPanelRoute
    data object Layers : LayerPanelRoute
    data class Detail(val pendingId: Long?) : LayerPanelRoute
    data class Filters(val indices: List<Int>, val category: String? = null) : LayerPanelRoute

    fun showsPopup(studio: Boolean): Boolean = this != Closed && (!studio || this != Layers)

    fun consumeDetail(id: Long): LayerPanelRoute =
        if (this is Detail && pendingId == id) Detail(null) else this
}
