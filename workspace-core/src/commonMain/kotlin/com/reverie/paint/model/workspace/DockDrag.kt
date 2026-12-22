// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

/** A proposed change. The host publishes the layout only on release, never on pointer movement. */
data class DockPreview(
    val layout: Workspace,
    val bounds: DockRect,
    val target: DockTarget? = null,
    val tabMarker: DockRect? = null,
)

/**
 * One gesture against a stable geometry snapshot. All coordinates are absolute workspace dp.
 * Discard the session on cancellation or an external layout change. No device or Compose state is retained.
 */
sealed class DockDrag(protected val geometry: DockGeometry) {
    abstract fun update(x: Float, y: Float, floatOnly: Boolean = false): DockPreview?

    /** Pointer-up can have a different position from the last move, particularly on a fast flick. */
    fun drop(x: Float, y: Float, floatOnly: Boolean = false): Workspace {
        if (geometry.workspace.locked || !x.isFinite() || !y.isFinite()) return geometry.workspace
        return update(x, y, floatOnly)?.layout ?: floatingLayout()
    }

    protected open fun floatingLayout() = geometry.workspace

    class Move(
        geometry: DockGeometry,
        val source: DockNode,
        val original: DockRect,
        downX: Float,
        downY: Float,
        private val pointer: DockPointer,
    ) : DockDrag(geometry) {
        private val floating = geometry.floating.any { it.node == source }
        // The timeline needs horizontal space for frames when detached from the canvas.
        private val editor = source is Tabs && DockItem.CANVAS !in source.items && DockItem.TIMELINE !in source.items
        private val initial = if (floating) original else original.copy(
            w = minOf(original.w, if (editor) 355f else geometry.width * .8f),
            h = minOf(original.h, if (editor) 490f else geometry.height * .85f),
        ).fit(source, geometry.floatingArea)
        private val grabX = (downX - original.x) * initial.w / original.w.coerceAtLeast(1f)
        // Keep the title under the pointer even when a tall dock becomes a short window.
        private val grabY = (downY - original.y).coerceIn(0f, initial.h)
        private var lastX = downX
        private var lastY = downY
        private var snapped: DockPreview? = null

        var travel: DockRect = initial
            private set

        override fun floatingLayout() = geometry.workspace.move(source, null, travel)

        private fun target(x: Float, y: Float): DockTarget? =
            geometry.target(source, x, y, pointer)?.takeUnless { it.node == source }

        override fun update(x: Float, y: Float, floatOnly: Boolean): DockPreview? {
            if (!x.isFinite() || !y.isFinite() || geometry.workspace.locked) return null
            travel = initial.copy(x = x - grabX, y = y - grabY).fit(source, geometry.floatingArea)
            val previous = snapped
            if (floatOnly) {
                snapped = null
                return null
            }
            val next = target(x, y)
            // Probe just inside the previous zone. A small tremor does not release a dock,
            // but a jump across an entire zone must switch immediately, even in one event.
            if (previous != null && next != previous.target) {
                // A 6 dp edge next to a top tab row must remain reachable in both directions.
                val topTabs = y <= HANDLE_HEIGHT && (previous.target?.side == Side.TAB || next?.side == Side.TAB)
                val margin = if (topTabs) minOf(3f, pointer.releaseMargin) else pointer.releaseMargin
                val px = lastX.coerceIn(x - margin, x + margin)
                val py = lastY.coerceIn(y - margin, y + margin)
                if (target(px, py) == previous.target) return previous
            }
            lastX = x
            lastY = y
            if (next == previous?.target) return previous
            snapped = next?.let(::preview)
            return snapped
        }

        private fun preview(target: DockTarget): DockPreview {
            val layout = geometry.workspace.move(source, target, travel)
            val cells = geometry.preview(layout).cells.filter { cell -> cell.node.items.any { it in source.items } }
            val left = cells.minOf { it.bounds.x }
            val top = cells.minOf { it.bounds.y }
            val bounds = DockRect(
                left, top, cells.maxOf { it.bounds.x + it.bounds.w } - left,
                cells.maxOf { it.bounds.y + it.bounds.h } - top,
            )
            // Highlight the actual resulting tab span, including reordering within the same group.
            val tabs = cells.singleOrNull()?.node as? Tabs
            val marker = if (tabs != null && target.node is Tabs && target.side == Side.TAB) {
                val width = (bounds.w - TAB_GRIP - TAB_CLOSE).coerceAtLeast(0f) / tabs.items.size
                val start = tabs.items.indexOf(source.items.first())
                DockRect(bounds.x + TAB_GRIP + start * width, top, width * source.items.size, HANDLE_HEIGHT)
            } else null
            return DockPreview(layout, bounds, target, marker)
        }
    }

    class Divide(
        geometry: DockGeometry,
        private val divider: Divider,
        private val downX: Float,
        private val downY: Float,
    ) : DockDrag(geometry) {
        override fun update(x: Float, y: Float, floatOnly: Boolean): DockPreview? {
            if (!x.isFinite() || !y.isFinite() || geometry.workspace.locked) return null
            val grip = divider.grip
            val ratio = divider.ratio(grip.x + grip.w / 2 + x - downX, grip.y + grip.h / 2 + y - downY)
            val next = geometry.workspace.divide(divider.split, ratio)
            val moved = geometry.preview(next).dividers.firstOrNull {
                it.split.items == divider.split.items && it.area == divider.area
            } ?: return null
            return DockPreview(next, moved.grip)
        }
    }

    class Resize(
        geometry: DockGeometry,
        private val window: DockWindow,
        private val original: DockRect,
        private val downX: Float,
        private val downY: Float,
    ) : DockDrag(geometry) {
        override fun update(x: Float, y: Float, floatOnly: Boolean): DockPreview? {
            if (!x.isFinite() || !y.isFinite() || geometry.workspace.locked) return null
            val area = geometry.floatingArea
            val rect = original.copy(
                w = (original.w + x - downX).coerceIn(0f, (area.x + area.w - original.x).coerceAtLeast(0f)),
                h = (original.h + y - downY).coerceIn(0f, (area.y + area.h - original.y).coerceAtLeast(0f)),
            ).fit(window.root, area)
            return DockPreview(geometry.workspace.resize(window, rect), rect)
        }
    }
}
