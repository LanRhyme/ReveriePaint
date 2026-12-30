// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PanelBounds
import com.reverie.paint.model.PanelDefaults
import com.reverie.paint.model.PanelMeta
import com.reverie.paint.model.PanelQuad
import com.reverie.paint.model.PanelStyle
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.insetForDefaultGaps
import com.reverie.paint.model.resolve
import com.reverie.paint.model.segmentCutsQuad

internal const val PANEL_GRID_LIMIT = 5
internal const val PANEL_GAP_LIMIT = 64f
internal const val PANEL_BORDER_LIMIT = 32f
internal const val PANEL_RADIUS_LIMIT = 48f
private const val MIN_PANEL_AREA = 64f

/** One full gutter at the page edge, one shared gutter between adjacent panels. */
private fun StudioPanelPage.grid(rows: Int, columns: Int, style: PanelDefaults): List<PanelQuad> {
    if (rows !in 1..PANEL_GRID_LIMIT || columns !in 1..PANEL_GRID_LIMIT) return emptyList()
    val x = style.hGap
    val y = style.vGap
    if (x !in 0f..PANEL_GAP_LIMIT || y !in 0f..PANEL_GAP_LIMIT) return emptyList()
    val dx = (width - x) / columns
    val dy = (height - y) / rows
    if (dx <= x || dy <= y) return emptyList()
    val quads = List(rows * columns) { index ->
        val left = index % columns * dx + x / 2f
        val top = index / columns * dy + y / 2f
        insetForDefaultGaps(PanelBounds(left, top, left + dx, top + dy), x / 2f, y / 2f)
    }
    return if (quads.any { it.isDegenerate(MIN_PANEL_AREA) }) emptyList() else quads
}

private fun StudioPanelPage.creationDefaults(): PanelDefaults {
    val d = defaults.copy(
        borderWidth = defaults.borderWidth.coerceIn(0f, PANEL_BORDER_LIMIT),
        cornerRadius = defaults.cornerRadius.coerceIn(0f, PANEL_RADIUS_LIMIT),
        hGap = defaults.hGap.coerceIn(0f, PANEL_GAP_LIMIT),
        vGap = defaults.vGap.coerceIn(0f, PANEL_GAP_LIMIT),
    )
    // A small canvas can be narrower than the two default margins together.
    return if (grid(1, 1, d).isEmpty()) d.copy(hGap = 0f, vGap = 0f) else d
}

internal fun StudioPanelPage.panelDraft(groupId: Long? = activeGroupId): StudioPanelDraft {
    val group = groups.firstOrNull { it.id == groupId }
    return StudioPanelDraft(this, group, if (group == null) creationDefaults() else defaults)
}

/** A draft targets a whole content group. Indices also distinguish unsaved pieces, all of which have ID 0. */
internal data class StudioPanelDraft(
    val page: StudioPanelPage,
    val group: StudioPanelGroup?,
    val defaults: PanelDefaults,
    val rows: Int = 1,
    val columns: Int = 1,
    val panels: List<PanelMeta> = group?.panels.orEmpty(),
    val index: Int = 0,
) {
    val creating get() = group == null
    val selected get() = panels.getOrNull(index)
    val editable get() = group == null || (group.editable && selected != null)
    val canSplit get() = group != null && editable && panels.size < group.maxPanels
    val style get() = selected?.style ?: PanelStyle()
    val crop get() = if (creating) defaults.cropEnabled else panels.all { it.cropEnabled }
    val overCapacity get() = creating && rows * columns > page.capacity
    val quads = if (creating) page.grid(rows, columns, defaults) else panels.map { it.quad }
    val dirty = if (creating) rows != 1 || columns != 1 || defaults != page.creationDefaults()
        else panels != group?.panels

    fun edit(): StudioPanelEdit? {
        if (!editable || quads.isEmpty() || overCapacity) return null
        if (group == null) return StudioPanelEdit.Create(quads, defaults)
        if (!dirty || panels.size !in group.panels.size..group.maxPanels) return null
        // Neither selecting a panel nor a split may replace an existing panel or its drawing identity.
        for ((i, old) in group.panels.withIndex()) {
            if (old.panelId <= 0L || old.panelId != panels[i].panelId || old.drawId != panels[i].drawId) return null
        }
        for (i in group.panels.size until panels.size) {
            val added = panels[i]
            if (added.panelId != 0L || group.panels.none { it.drawId == added.drawId }) return null
        }
        return StudioPanelEdit.Update(group.id, panels)
    }

    fun select(target: Int) = if (target in panels.indices) copy(index = target) else this

    fun grid(rows: Int = this.rows, columns: Int = this.columns): StudioPanelDraft {
        if (!creating || rows !in 1..PANEL_GRID_LIMIT || columns !in 1..PANEL_GRID_LIMIT) return this
        return copy(rows = rows, columns = columns)
    }

    fun gaps(horizontal: Float = defaults.hGap, vertical: Float = defaults.vGap): StudioPanelDraft {
        if (!creating || horizontal !in 0f..PANEL_GAP_LIMIT || vertical !in 0f..PANEL_GAP_LIMIT) return this
        return copy(defaults = defaults.copy(hGap = horizontal, vGap = vertical))
    }

    fun styled(next: PanelStyle): StudioPanelDraft {
        if (!editable || next == style) return this
        fun invalid(value: Float?, before: Float?, max: Float) = value != null && value != before && value !in 0f..max
        if (invalid(next.borderWidth, style.borderWidth, PANEL_BORDER_LIMIT)) return this
        if (invalid(next.cornerRadius, style.cornerRadius, PANEL_RADIUS_LIMIT)) return this
        if (!creating) return replace(panels[index].copy(style = next))
        val resolved = next.resolve(defaults)
        return copy(
            defaults = defaults.copy(
                borderWidth = resolved.borderWidth, borderColor = resolved.borderColor,
                cornerRadius = resolved.cornerRadius, fillEnabled = resolved.fillEnabled,
                fillColor = resolved.fillColor,
            ),
        )
    }

    fun cropped(enabled: Boolean): StudioPanelDraft = when {
        !editable -> this
        creating -> copy(defaults = defaults.copy(cropEnabled = enabled))
        else -> copy(panels = panels.map { it.copy(cropEnabled = enabled) })
    }

    private fun replace(panel: PanelMeta): StudioPanelDraft =
        copy(panels = panels.toMutableList().also { it[index] = panel })

    /** The drag is relative to the initial geometry so returning to the pointer origin restores it exactly. */
    fun drag(corner: Int?, delta: Point2D): StudioPanelDraft? {
        val before = selected ?: return null
        if (!editable || !delta.x.isFinite() || !delta.y.isFinite()) return null
        val source = before.quad
        val points = source.corners
        if (corner != null && corner !in points.indices) return null
        val bounds = if (corner == null) source.bounds() else {
            val p = points[corner]
            PanelBounds(p.x, p.y, p.x, p.y)
        }
        // Imported artwork can extend beyond an edge. Never snap it back on the first movement.
        val shift = Point2D(
            delta.x.coerceIn(minOf(0f, -bounds.left), maxOf(0f, page.width - bounds.right)),
            delta.y.coerceIn(minOf(0f, -bounds.top), maxOf(0f, page.height - bounds.bottom)),
        )
        val quad = if (corner == null) source.movedBy(shift) else {
            PanelQuad(points.toMutableList().also { it[corner] = points[corner] + shift })
        }
        if (quad == source) return this
        if (!quad.validChange(source)) return null
        return replace(before.copy(quad = quad))
    }

    /** The larger half keeps its identity. The host assigns an ID to each new half in a single undo step. */
    fun split(start: Point2D, end: Point2D, gap: Float, extend: Float = 0f): StudioPanelDraft? {
        val original = selected ?: return null
        if (!canSplit || gap !in 0f..PANEL_GAP_LIMIT || !segmentCutsQuad(original.quad, start, end, extend)) return null
        val (a, b) = original.quad.cutByLine(start, end, gap / 2f) ?: return null
        if (!a.validChange(original.quad) || !b.validChange(original.quad)) return null
        val keepA = a.area() >= b.area()
        val all = panels.toMutableList()
        all[index] = original.copy(quad = if (keepA) a else b)
        all.add(original.copy(quad = if (keepA) b else a, panelId = 0L))
        return copy(panels = all)
    }

    fun splitCenter(vertical: Boolean, gap: Float): StudioPanelDraft? {
        val shape = selected?.quad ?: return null
        val center = shape.centroid()
        val b = shape.bounds()
        return if (vertical) {
            split(Point2D(center.x, b.top - 1), Point2D(center.x, b.bottom + 1), gap)
        } else {
            split(Point2D(b.left - 1, center.y), Point2D(b.right + 1, center.y), gap)
        }
    }

    private fun PanelQuad.validChange(source: PanelQuad): Boolean =
        !isDegenerate(MIN_PANEL_AREA) && signedArea() * source.signedArea() > 0f &&
            overlapsCanvas(page.width, page.height)
}
