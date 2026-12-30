// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.resolve
import com.reverie.paint.model.serializePanelMetas

internal data class PanelNames(
    val root: String,
    val fill: String,
    val content: String,
    val border: String,
    val group: String,
)

internal data class PanelGroup(val name: String, val panels: List<PanelMeta>)

/** IDs are those of the snapshot that the user edited, never indices captured by a dialog. */
internal data class PanelChange(
    val revision: Long,
    val defaults: PanelDefaults,
    val names: PanelNames,
    val groups: List<PanelGroup>,
    val rootId: Long = 0,
    val groupId: Long = 0,
    val fillId: Long = 0,
    val borderId: Long = 0,
) {
    internal class Packet(
        val names: Array<String>,
        val records: Array<String>,
        val groupInfo: IntArray,
        val styles: IntArray,
        val coordinates: FloatArray,
    )

    /**
     * One record per group. Build every outline and check the combined document before allocating
     * native planes. A split shares the original content layer and gets one mask with several islands.
     */
    fun encode(doc: DocumentInfo): Packet? {
        val limit = ReverieCoreBridge.MAX_LAYERS
        if (doc.revision != revision || groups.size !in 1..limit / 5) return null
        if (groups.any { it.panels.size !in 1..limit } || groups.sumOf { it.panels.size } > limit) return null
        if (groupId != 0L && (groups.size != 1 || doc.layers.none { it.id == groupId && it.node.panelJson != null })) {
            return null
        }
        val labels = arrayOf(names.root, names.fill, names.content, names.border) + groups.map { it.name }
        if (labels.any { it.length > ReverieCoreBridge.MAX_NAME_LENGTH }) return null
        val records = try {
            val values = Array(groups.size + 1) { i ->
                if (i == 0) PanelMetadata.encodeDefaults(defaults) else serializePanelMetas(groups[i - 1].panels)
            }
            val merged = doc.layers.mapNotNullTo(mutableListOf()) { if (it.id == groupId) null else it.node.panelJson }
            if (rootId == 0L && groupId == 0L) merged += values[0]
            merged.addAll(values.drop(1))
            PanelMetadata.validateGroups(merged)
            values
        } catch (_: IllegalArgumentException) {
            return null
        }
        val groupInfo = IntArray(groups.size * 2)
        val rings = ArrayList<List<Point2D>>()
        val styles = IntArray(groups.sumOf { it.panels.size } * 4)
        var cursor = 0
        for ((i, group) in groups.withIndex()) {
            val crop = group.panels.first().cropEnabled
            if (group.panels.any { it.cropEnabled != crop }) return null
            groupInfo[2 * i] = group.panels.size
            groupInfo[2 * i + 1] = if (crop) 1 else 0
            for (panel in group.panels) {
                val quad = panel.quad
                val style = panel.style.resolve(defaults)
                val outer = quad.roundedCorners(style.cornerRadius)
                val inset = quad.insetBorder(style.borderWidth)
                val inner = if (inset === quad) emptyList() else inset.roundedCorners(style.cornerRadius)
                // Match readPanelChange. Inner is empty for a solid border or a disabled border.
                styles[cursor++] = outer.size
                styles[cursor++] = inner.size
                styles[cursor++] = if (style.fillEnabled) style.fillColor else 0
                styles[cursor++] = if (style.borderWidth > 0f) style.borderColor else 0
                rings.add(outer)
                rings.add(inner)
            }
        }
        val coordinates = FloatArray(rings.sumOf { it.size } * 2)
        cursor = 0
        for (ring in rings) for (point in ring) {
            if (!point.x.isFinite() || !point.y.isFinite()) return null
            coordinates[cursor++] = point.x
            coordinates[cursor++] = point.y
        }
        return Packet(labels, records, groupInfo, styles, coordinates)
    }
}
