// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.document.transformGroup

internal fun DocumentInfo.mapPanelGeometry(
    sx: Double = 1.0, sy: Double = 1.0, dx: Int = 0, dy: Int = 0, swapAxes: Boolean = false,
): Array<String>? {
    if (layers.none { it.node.panelJson != null }) return emptyArray()
    return try {
        val groups = Array(layers.size) { index ->
            val json = layers[index].node.panelJson
            if (json == null) "" else PanelMetadata.transformGroup(json, sx, sy, dx, dy, swapAxes)
        }
        PanelMetadata.validateGroups(groups.filter { it.isNotEmpty() })
        groups
    } catch (_: IllegalArgumentException) {
        // Invalid or unrepresentable geometry must leave both pixels and history untouched.
        null
    }
}
