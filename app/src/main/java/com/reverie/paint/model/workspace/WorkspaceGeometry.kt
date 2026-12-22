// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import kotlin.math.min

const val BAR_SIZE = 42f
const val HANDLE_HEIGHT = 26f
const val GUTTER = 6f

/** All sizes are in workspace dp, including floating windows. Fit only at display time. */
data class DockRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    init {
        require(x.isFinite() && y.isFinite() && w.isFinite() && h.isFinite() && w >= 0f && h >= 0f)
    }

    fun contains(px: Float, py: Float) = px >= x && px < x + w && py >= y && py < y + h

    fun fit(node: DockNode, area: DockRect): DockRect {
        val mw = if (node is Rail && node.item == DockItem.TOP && node.vertical) BAR_SIZE
        else w.coerceAtLeast(node.minimum(true, h))
        val mh = if (node is Rail && node.item == DockItem.TOP && !node.vertical) BAR_SIZE
        else h.coerceAtLeast(node.minimum(false, w))
        val fw = min(mw, area.w)
        val fh = min(mh, area.h)
        return DockRect(
            x.coerceIn(area.x, area.x + (area.w - fw)),
            y.coerceIn(area.y, area.y + (area.h - fh)),
            fw, fh,
        )
    }
}

private fun DockNode.minimum(across: Boolean, cross: Float = 0f): Float = when (this) {
    EmptyDock -> if (across) 220f else 160f
    is Rail -> when {
        item == DockItem.TOP -> if (vertical == across) BAR_SIZE else 216f
        item == DockItem.SLIDERS && vertical != across && cross < 160f -> 196f
        item == DockItem.TOOLS && vertical != across && cross < 70f -> 69f
        else -> BAR_SIZE
    }
    is Tabs -> when {
        across -> if (items.all { it == DockItem.QUICK_LAYER }) 190f else 260f
        DockItem.COLOR in items -> 300f
        items.any { it == DockItem.QUICK_OKLCH || it == DockItem.QUICK_COLOR } -> 240f
        items.all { it == DockItem.QUICK_ACTION || it == DockItem.QUICK_BRUSH } -> 106f
        else -> 208f
    }
    is Split -> {
        val a = first.minimum(across)
        val b = second.minimum(across)
        if (this.across == across) a + b + GUTTER else maxOf(a, b)
    }
}

data class Divider(val split: Split, val area: DockRect, val grip: DockRect, val window: DockWindow? = null) {
    fun ratio(x: Float, y: Float): Float = if (split.across) {
        (x - area.x - GUTTER / 2) / (area.w - GUTTER).coerceAtLeast(1f)
    } else {
        (y - area.y - GUTTER / 2) / (area.h - GUTTER).coerceAtLeast(1f)
    }
}

data class Placement(val node: DockNode, val bounds: DockRect, val window: DockWindow?)

data class RailFlow(val vertical: Boolean, val lanes: Int)

/** The saved rail orientation and lane count are initial sizing hints, never limits on the live grid. */
data class RailMetrics(val toolCount: Int = 6, val sliderLength: Int = 175) {
    private val tools get() = toolCount.coerceAtLeast(1)

    fun flow(rail: Rail, bounds: DockRect): RailFlow {
        val vertical = when (rail.item) {
            DockItem.TOOLS -> bounds.h >= 69f && bounds.w < tools * 32f + 37f
            DockItem.SLIDERS -> {
                // A short shelf should use the long axis, even when originally docked on the left.
                val preferred = sliderLength + 90f
                bounds.h >= preferred || bounds.h >= bounds.w
            }
            else -> rail.vertical
        }
        val span = if (vertical) bounds.w else bounds.h
        val capacity = (span / 36f).toInt().coerceAtLeast(1)
        val lanes = when (rail.item) {
            DockItem.TOOLS -> if (vertical) min(capacity, tools) else 1
            DockItem.SLIDERS -> min(capacity, 3)
            else -> 1
        }
        return RailFlow(vertical, lanes)
    }

    fun preferred(node: DockNode, axis: Boolean, cross: Float): Float? {
        if (node is Split && node.across != axis) {
            val a = preferred(node.first, axis, cross)
            val b = preferred(node.second, axis, cross)
            if (a == null && b == null) return null
            return maxOf(a ?: node.first.minimum(axis), b ?: node.second.minimum(axis))
        }
        if (node !is Rail) return null
        if (node.vertical == axis) return node.thickness
        return when (node.item) {
            DockItem.TOOLS -> {
                val lanes = (cross / 36f).toInt().coerceAtLeast(1)
                if (cross >= tools * 32f + 37f) BAR_SIZE else 37f + 32f * ((tools + lanes - 1) / lanes)
            }
            DockItem.SLIDERS -> 80f + (if (cross < 72f) 2 else 1) * (sliderLength + 20f)
            else -> 440f
        }
    }
}

/** Flatten the tree so a panel and its contents keep their composition identity when reparented. */
class DockGeometry(
    val workspace: Workspace,
    val width: Float,
    val height: Float,
    val floatingArea: DockRect = DockRect(0f, 0f, width, height),
    val rails: RailMetrics = RailMetrics(),
) {
    val cells = mutableListOf<Placement>()
    val dividers = mutableListOf<Divider>()
    val floating = mutableListOf<Placement>()

    init {
        place(workspace.main, DockRect(0f, 0f, width, height), null)
        for (win in workspace.windows) {
            val rect = win.bounds.fit(win.root, floatingArea)
            floating += Placement(win.root, rect, win)
            val header = if (win.root is Split) min(HANDLE_HEIGHT, rect.h) else 0f
            place(win.root, rect.copy(y = rect.y + header, h = rect.h - header), win)
        }
    }

    fun preview(next: Workspace) = DockGeometry(next, width, height, floatingArea, rails)

    private fun place(node: DockNode, rect: DockRect, window: DockWindow?) {
        if (node !is Split) {
            cells += Placement(node, rect, window)
            return
        }
        val (x, y, w, h) = rect
        val across = node.across
        val span = if (across) w else h
        val fixedA = node.first is Rail && node.first.item == DockItem.TOP && node.first.vertical == across
        val fixedB = node.second is Rail && node.second.item == DockItem.TOP && node.second.vertical == across
        val gap = min(span, if (fixedA || fixedB) 1f else GUTTER)
        val room = span - gap
        val cross = if (across) h else w
        val a = node.first.minimum(across, cross)
        val b = node.second.minimum(across, cross)
        // A manually sized middle panel can disappear. Keep its ratio for reopening, but don't
        // stretch the tool grid across the vacant space while only the two strips remain.
        val pair = node.first is Rail && node.second is Rail && node.first.vertical != across &&
            node.second.vertical != across && DockItem.TOP !in node.items
        val first = if (node.autoSize || pair) rails.preferred(node.first, across, cross) else null
        val second = if (node.autoSize || pair) rails.preferred(node.second, across, cross) else null
        val requested = room * node.ratio
        val preferred = when {
            fixedA -> a
            fixedB -> room - b
            second != null && node.second is Rail && node.second.item == DockItem.TOOLS ->
                if (node.autoSize) room - second else maxOf(requested, room - second)
            first != null -> if (node.autoSize) first else minOf(requested, first)
            second != null -> room - second
            else -> requested
        }
        val cut = if (room < a + b) room * a / (a + b) else preferred.coerceIn(a, maxOf(a, room - b))
        val end = room - cut
        val grip = if (across) DockRect(x + cut, y, gap, h) else DockRect(x, y + cut, w, gap)
        if (!fixedA && !fixedB) dividers += Divider(node, rect, grip, window)
        place(node.first, if (across) rect.copy(w = cut) else rect.copy(h = cut), window)
        val rest = if (across) DockRect(x + cut + gap, y, end, h) else DockRect(x, y + cut + gap, w, end)
        place(node.second, rest, window)
    }

    fun target(source: DockNode, x: Float, y: Float): DockTarget? {
        if (x !in 0f..width || y !in 0f..height) return null
        // The screen perimeter attaches to the entire workspace, even over a thin tool strip.
        val perimeter = min(min(x, width - x), min(y, height - y))
        if (perimeter <= 14f && workspace.main.items.any { it !in source.items }) {
            val side = when (perimeter) {
                x -> Side.LEFT
                width - x -> Side.RIGHT
                y -> Side.ABOVE
                else -> Side.BELOW
            }
            return DockTarget(workspace.main, side)
        }
        // A gutter is a real insertion target, including the space between two narrow strips.
        val window = floating.lastOrNull { it.node != source && it.bounds.contains(x, y) }?.window
        val divider = dividers.lastOrNull { it.window == window && it.grip.contains(x, y) }
        if (divider != null) {
            val split = divider.split
            val first = split.first
            val second = split.second
            if (first is Rail && first != source) {
                return DockTarget(first, if (split.across) Side.RIGHT else Side.BELOW)
            }
            if (second is Rail && second != source) {
                return DockTarget(second, if (split.across) Side.LEFT else Side.ABOVE)
            }
        }
        val behind = cells.lastOrNull { cell ->
            cell.window == window && cell.bounds.contains(x, y)
        } ?: return null
        val node = behind.node
        val r = behind.bounds
        val dx = x - r.x
        val dy = y - r.y
        if (node === EmptyDock) {
            // Preserve free motion over the former canvas area. Only snap into its center target.
            return if (kotlin.math.abs(dx - r.w / 2) <= 60f && kotlin.math.abs(dy - r.h / 2) <= 44f) {
                DockTarget(node, Side.TAB)
            } else null
        }
        // Keep narrow edges for parallel docking. The middle of a rail accepts a stack along its length.
        if (node is Rail && node != source) {
            val cross = if (node.vertical) dx / r.w else dy / r.h
            if (cross in 0.18f..0.82f) {
                val side = if (node.vertical) {
                    if (dy < r.h / 2) Side.ABOVE else Side.BELOW
                } else {
                    if (dx < r.w / 2) Side.LEFT else Side.RIGHT
                }
                return DockTarget(node, side)
            }
        }
        if (node is Tabs && source is Tabs && dy < HANDLE_HEIGHT && r.w > 0) {
            val tabWidth = ((r.w - 54f) / node.items.size).coerceAtLeast(1f)
            val index = ((dx - 27f) / tabWidth + 0.5f).toInt().coerceIn(0, node.items.size)
            val before = node.items.drop(index).firstOrNull { it !in source.items }
            return DockTarget(node, Side.TAB, before)
        }
        val edge = min(min(dx, r.w - dx), min(dy, r.h - dy))
        val side = when {
            edge > min(56f, min(r.w, r.h) * .25f) -> {
                if (source is Tabs && node is Tabs && DockItem.CANVAS !in node.items) Side.TAB else return null
            }
            edge == dx -> Side.LEFT
            edge == r.w - dx -> Side.RIGHT
            edge == dy -> Side.ABOVE
            else -> Side.BELOW
        }
        if (node == source) return null
        return DockTarget(node, side)
    }
}
