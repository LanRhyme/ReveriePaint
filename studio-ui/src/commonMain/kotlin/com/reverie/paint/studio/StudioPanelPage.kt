// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad

/** A read-only dialog snapshot. Capacity is the number of new independent groups, not planes. */
data class StudioPanelPage(
    val width: Int,
    val height: Int,
    val defaults: PanelDefaults,
    val groups: List<StudioPanelGroup>,
    val activeGroupId: Long?,
    val capacity: Int,
)

data class StudioPanelGroup(
    val id: Long,
    val name: String,
    val panels: List<PanelMeta>,
    val editable: Boolean,
    val maxPanels: Int = 128,
)

sealed interface StudioPanelEdit {
    data class Create(val quads: List<PanelQuad>, val defaults: PanelDefaults) : StudioPanelEdit

    /** Existing IDs retain their drawing. New parts of a split use panelId zero until commit. */
    data class Update(val groupId: Long, val panels: List<PanelMeta>) : StudioPanelEdit
}
