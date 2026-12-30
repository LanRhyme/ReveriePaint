// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.desktop.core.PanelChange
import com.reverie.paint.desktop.core.PanelGroup
import com.reverie.paint.desktop.core.PanelNames
import com.reverie.paint.desktop.core.ReverieCoreBridge
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.PanelDecoration
import com.reverie.paint.document.PanelMetadata
import com.reverie.paint.document.RasterLimits
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.panelDecoration
import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.parsePanelMetas
import com.reverie.paint.studio.StudioPanelEdit
import com.reverie.paint.studio.StudioPanelGroup
import com.reverie.paint.studio.StudioPanelPage

private const val PLANES_PER_GROUP = 5 // Three paint layers, one group and one attached mask.
private const val MIN_AREA = 64f

/** The dialog never owns pixels or live row numbers. The engine rechecks the revision at commit. */
internal class DesktopPanels(
    doc: DocumentInfo,
    timeline: RasterTimeline?,
    fallback: PanelDefaults?,
    limits: RasterLimits = desktopRasterLimits,
) {
    val page: StudioPanelPage
    private val revision = doc.revision
    private val rootId: Long
    private class Decorations(val fill: Long, val border: Long)
    private val targets = mutableMapOf<Long, Decorations>()

    init {
        val layers = doc.layers
        val parent = IntArray(layers.size) { i ->
            (i + 1..layers.lastIndex).firstOrNull { layers[it].node.depth < layers[i].node.depth } ?: -1
        }
        fun unlocked(row: Int, visible: Boolean = false): Boolean {
            var i = row
            while (i >= 0) {
                if (layers[i].locked || visible && !layers[i].visible) return false
                i = parent[i]
            }
            return true
        }
        fun generated(row: Int): Boolean {
            val layer = layers[row]
            val node = layer.node
            return node.paint && !node.hasText && node.stroke == null && !node.hasMask && !layer.alphaLocked &&
                !layer.isReference && !layer.isBackground && !layer.locked &&
                timeline?.tracks?.none { it.layer == row } != false && timeline?.motion?.containsKey(row) != true
        }

        val panels = linkedMapOf<Int, List<PanelMeta>>()
        var root = -1
        var defaults = fallback ?: PanelMetadata.defaults
        for (row in layers.indices.reversed()) {
            val raw = layers[row].node.panelJson ?: continue
            val settings = PanelMetadata.parseDefaults(raw)
            if (settings != null) {
                root = row
                defaults = settings
                continue
            }
            val items = parsePanelMetas(raw)
            if (items.isNotEmpty()) panels[row] = items
        }
        // Earlier Android files sometimes only marked the individual groups.
        if (root < 0 && panels.isNotEmpty()) root = panels.keys.map { parent[it] }.distinct().singleOrNull() ?: -1
        rootId = if (root < 0) 0L else layers[root].id
        val total = panels.values.sumOf { it.size }
        val drawableGroups = panels.values.flatMap { items -> items.map { it.drawId }.distinct() }
            .groupingBy { it }.eachCount()
        val groups = panels.map { (index, items) ->
            val group = layers[index]
            val node = group.node
            val direct = layers.indices.filter { parent[it] == index }
            fun role(kind: PanelDecoration) = direct.singleOrNull { panelDecoration(layers[it].name) == kind }
            val fill = role(PanelDecoration.Fill)
            val border = role(PanelDecoration.Border)
            val max = minOf(ReverieCoreBridge.MAX_LAYERS, PanelMetadata.MAX_PANELS - total + items.size)
            // Never redraw over renamed/missing decorations, linked groups or an animated plane.
            // Other content (including additional children) stays in the native tree untouched.
            if (fill != null && border != null && fill < border && direct.size >= 3 && node.hasMask &&
                !node.maskLocked && unlocked(index) && generated(fill) && generated(border) &&
                timeline?.motion?.containsKey(index) != true && items.size <= max &&
                items.all { drawableGroups[it.drawId] == 1 && it.quad.isConvexEitherWay() } &&
                items.all { it.cropEnabled == items.first().cropEnabled }
            ) {
                targets[group.id] = Decorations(layers[fill].id, layers[border].id)
            }
            StudioPanelGroup(group.id, group.name, items, group.id in targets, max)
        }
        val room = limits.planeLimit(doc.width, doc.height, timeline) - doc.planeCount - if (root < 0) 1 else 0
        val capacity = if (root >= 0 && (!unlocked(root, true) || layers[root].node.depth + 2 > LayerNode.MAX_DEPTH)) {
            0
        } else minOf(room / PLANES_PER_GROUP, PanelMetadata.MAX_PANELS - total).coerceIn(0, 25)
        var row = doc.active
        while (row >= 0 && row !in panels) row = parent[row]
        page = StudioPanelPage(doc.width, doc.height, defaults, groups, layers.getOrNull(row)?.id, capacity)
    }

    fun plan(input: StudioPanelEdit, names: PanelNames): PanelChange? {
        val ids = PanelIds(page.groups.flatMap { it.panels })
        return when (input) {
            is StudioPanelEdit.Create -> {
                if (input.quads.size !in 1..page.capacity || input.quads.any { !it.validNewShape() }) return null
                val defaults = if (rootId == 0L && page.groups.isEmpty()) input.defaults else page.defaults
                val style = input.defaults.overrides(defaults)
                val added = input.quads.mapIndexed { i, quad ->
                    val meta = PanelMeta(quad, style, input.defaults.cropEnabled, ids.next())
                    PanelGroup("${names.group} ${page.groups.size + i + 1}", listOf(meta))
                }
                PanelChange(revision, defaults, names, added, rootId = rootId)
            }
            is StudioPanelEdit.Update -> {
                val target = targets[input.groupId] ?: return null
                val original = page.groups.singleOrNull { it.id == input.groupId } ?: return null
                val before = original.panels
                if (input.panels == before || input.panels.size !in before.size..original.maxPanels) return null
                val updated = input.panels.mapIndexed { i, item ->
                    val old = before.getOrNull(i)
                    if (item.quad != old?.quad && !item.quad.validNewShape()) return null
                    if (old == null) {
                        if (item.panelId != 0L || before.none { it.drawId == item.drawId }) return null
                        item.copy(panelId = ids.next())
                    } else {
                        if (item.panelId != old.panelId || item.drawId != old.drawId) return null
                        item
                    }
                }
                PanelChange(
                    revision, page.defaults, names, listOf(PanelGroup(original.name, updated)), rootId,
                    original.id, target.fill, target.border,
                )
            }
        }
    }

    private fun PanelQuad.validNewShape(): Boolean =
        !isDegenerate(MIN_AREA) && overlapsCanvas(page.width, page.height)
}

private fun PanelDefaults.overrides(page: PanelDefaults) = PanelStyle(
    borderWidth = borderWidth.takeUnless { it == page.borderWidth },
    borderColor = borderColor.takeUnless { it == page.borderColor },
    cornerRadius = cornerRadius.takeUnless { it == page.cornerRadius },
    fillColor = fillColor.takeUnless { it == page.fillColor },
    fillEnabled = fillEnabled.takeUnless { it == page.fillEnabled },
)

/** Old shared drawing IDs may be signed native addresses. Keep them opaque and never reuse one. */
private class PanelIds(items: List<PanelMeta>) {
    private val used = items.flatMapTo(mutableSetOf()) { listOf(it.panelId, it.drawId) }
    private var last = items.maxOfOrNull { it.panelId } ?: 0L
    fun next(): Long {
        do {
            last = if (last == Long.MAX_VALUE) 1 else last + 1
        } while (!used.add(last))
        return last
    }
}
