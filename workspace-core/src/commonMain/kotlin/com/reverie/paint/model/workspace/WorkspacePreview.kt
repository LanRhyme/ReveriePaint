// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.DockItem.*

/** A tablet-sized reference for the two hosts' layout chooser. */
object WorkspacePreview {
    const val WIDTH = 1200f
    const val HEIGHT = 800f
    val studio = DockGeometry(Workspace.default(), WIDTH, HEIGHT).cells.associate {
        it.node.items.first() to it.bounds
    }

    fun bars(mode: WorkspaceMode, config: FloatingUiConfig, leftHand: Boolean, buttons: Int) =
        if (mode == WorkspaceMode.STUDIO) studio
        else paintingBars(mode, config, leftHand, WIDTH, HEIGHT, buttons)
}

/** Layout in workspace dp. Never write constrained positions back into the user's preferences. */
fun paintingBars(
    mode: WorkspaceMode,
    config: FloatingUiConfig,
    leftHand: Boolean,
    width: Float,
    height: Float,
    buttons: Int = 5,
    sliderLength: Int = 175,
): Map<DockItem, DockRect> {
    if (mode == WorkspaceMode.STUDIO || !width.isFinite() || !height.isFinite() || width <= 0 || height <= 0) {
        return emptyMap()
    }
    val sliderSpan = 90f + 2 * sliderLength.coerceIn(100, 260)
    if (mode == WorkspaceMode.ATTACHED) {
        val size = minOf(36f, width, height)
        val x = if (leftHand) width - size else 0f
        val bar = minOf(width, 176f)
        val available = (height - 48f).coerceAtLeast(0f)
        val gap = minOf(if (available < 520f) 8f else 48f, available / 8f)
        val tools = minOf(200f, (available - gap) * .45f)
        val sliders = minOf(sliderSpan, available - gap - tools)
        return mapOf(
            TOP to DockRect(if (leftHand) 0f else width - bar, 0f, bar, size),
            TOOLS to DockRect(x, height - sliders - gap - tools, size, tools),
            SLIDERS to DockRect(x, height - sliders, size, sliders),
        )
    }
    val slots = FloatingRailSlots(config)
    val margin = config.marginDp.coerceIn(8, 48).toFloat()
    // The five fixed actions must stay usable even when all three bars share one short edge.
    val minimum = mapOf(TOP to 176f, TOOLS to 72f, SLIDERS to 128f)
    val zoom = minOf(
        config.effectiveScale.takeIf { it.isFinite() }?.coerceIn(.7f * 1.13f, 1.4f * 1.13f) ?: 1.13f,
        minOf(width, height) / (2 * margin + minimum.values.sum() + 2 * 8f),
    )
    val thickness = 36f * zoom
    val inset = margin * zoom
    val gap = 8f * zoom
    val items = mapOf("TOPBAR" to TOP, "TOOLRAIL" to TOOLS, "SLIDERRAIL" to SLIDERS)
    val edges = items.entries.associate { (id, item) -> item to slots.positions.getValue(id).edge }
    val preferred = mapOf(TOP to buttons.coerceIn(5, 21) * 34f + 6, TOOLS to 200f, SLIDERS to sliderSpan)
    val result = mutableMapOf<DockItem, DockRect>()
    // Vertical strips go first. Reserve their actual bounds at each horizontal strip's height.
    val groups = slots.positions.keys.groupBy { slots.positions.getValue(it).edge to slots.inwardOffset(it) }
    for ((group, ids) in groups.entries.sortedBy { it.key.first.isHorizontal }) {
        val (edge, offset) = group
        val horizontal = edge.isHorizontal
        val axis = if (horizontal) width else height
        val depth = inset + offset * zoom
        val cross = when (edge) {
            PanelEdge.TOP, PanelEdge.LEFT -> depth
            PanelEdge.BOTTOM -> height - depth - thickness
            PanelEdge.RIGHT -> width - depth - thickness
        }
        var low = inset
        var high = axis - inset
        if (horizontal) {
            for ((item, rect) in result) {
                if (rect.y >= cross + thickness + gap || rect.y + rect.h + gap <= cross) continue
                val other = edges.getValue(item)
                if (other == PanelEdge.LEFT) low = maxOf(low, rect.x + rect.w + gap)
                if (other == PanelEdge.RIGHT) high = minOf(high, rect.x - gap)
            }
        }
        val sorted = ids.sortedBy { slots.positions.getValue(it).alignment }
        val free = (high - low - gap * (ids.size - 1)).coerceAtLeast(0f)
        val fixed = ids.sumOf { minimum.getValue(items.getValue(it)).toDouble() }.toFloat() * zoom
        val total = ids.sumOf { preferred.getValue(items.getValue(it)).toDouble() }.toFloat() * zoom
        val ratio = if (total <= fixed) 1f else ((free - fixed) / (total - fixed)).coerceIn(0f, 1f)
        var remaining = (free - total).coerceAtLeast(0f)
        for (id in sorted) {
            val item = items.getValue(id)
            val base = minimum.getValue(item)
            val length = (base + (preferred.getValue(item) - base) * ratio) * zoom
            val along = when (slots.positions.getValue(id).alignment) {
                PanelAlignment.START -> low
                PanelAlignment.CENTER -> ((axis - length) / 2).coerceIn(low, low + remaining.coerceAtLeast(0f))
                PanelAlignment.END -> low + remaining
            }
            result[item] = if (horizontal) DockRect(along, cross, length, thickness)
            else DockRect(cross, along, thickness, length)
            remaining -= along - low
            low = along + length + gap
        }
    }
    return result
}
