// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

/** The legacy switch remains the source of truth until the user explicitly picks a layout. */
enum class WorkspaceMode {
    ATTACHED, FLOATING, STUDIO;

    /** The studio has its own layout and must retain the last choice for the two legacy hosts. */
    fun legacyFloating(previous: Boolean): Boolean = when (this) {
        ATTACHED -> false
        FLOATING -> true
        STUDIO -> previous
    }

    companion object {
        fun restore(value: String?, wasFloating: Boolean): WorkspaceMode =
            entries.find { it.name == value } ?: if (wasFloating) FLOATING else ATTACHED
    }
}

enum class DockItem(val toolbar: Boolean = false) {
    TOP(true), TOOLS(true), SLIDERS(true), CANVAS, BRUSH, COLOR, LAYERS,
    REFERENCE, QUICK_ACTION, QUICK_BRUSH, QUICK_COLOR, QUICK_OKLCH, QUICK_LAYER, MIXING, PLUGINS, TIMELINE;

    val maxLanes get() = when (this) {
        TOOLS -> 4
        SLIDERS -> 3
        else -> 1
    }

    fun single(): DockNode = if (toolbar) Rail(this, vertical = this != TOP) else Tabs(listOf(this))
}

sealed interface DockNode {
    val items: List<DockItem>
}

/** A standalone quick brush can shrink to one strip, but remains a normal tab when grouped. */
val DockNode.isBrushStrip: Boolean
    get() = this is Tabs && items.size == 1 && active == DockItem.QUICK_BRUSH

data object EmptyDock : DockNode {
    override val items = emptyList<DockItem>()
}

data class Rail(val item: DockItem, val vertical: Boolean, val lanes: Int = 1) : DockNode {
    init { require(item.toolbar && lanes in 1..item.maxLanes) }
    val thickness get() = BAR_SIZE + (lanes - 1) * 36f
    override val items = listOf(item)
}

data class Tabs(override val items: List<DockItem>, val active: DockItem = items.first()) : DockNode {
    init { require(active in items && items.none { it.toolbar }) }
}

data class Split(
    val across: Boolean,
    val first: DockNode,
    val second: DockNode,
    val ratio: Float = 0.5f,
    val autoSize: Boolean = first is Rail || second is Rail,
) : DockNode {
    init { require(ratio in 0.01f..0.99f) }
    override val items = first.items + second.items
}

data class DockWindow(val root: DockNode, val bounds: DockRect)

enum class Side { LEFT, RIGHT, ABOVE, BELOW, TAB }

data class DockTarget(val node: DockNode, val side: Side, val before: DockItem? = null)

private fun DockNode.placeholders(): Int = when (this) {
    EmptyDock -> 1
    is Split -> first.placeholders() + second.placeholders()
    else -> 0
}

private fun DockNode.without(remove: List<DockItem>): DockNode? = when {
    items.none { it in remove } -> this
    this is Split -> {
        val a = first.without(remove)
        val b = second.without(remove)
        when {
            a == null -> b
            b == null -> a
            else -> copy(first = a, second = b)
        }
    }
    this is Tabs -> (items - remove.toSet()).takeIf { it.isNotEmpty() }?.let {
        Tabs(it, if (active in it) active else it.first())
    }
    else -> null
}

private fun DockNode.collapseEmpty(): DockNode = when {
    this !is Split -> this
    first == EmptyDock -> second.collapseEmpty()
    second == EmptyDock -> first.collapseEmpty()
    else -> copy(first = first.collapseEmpty(), second = second.collapseEmpty())
}

private fun DockNode.replace(node: DockNode, replacement: DockNode): DockNode = when {
    this == node -> replacement
    this is Split -> copy(first = first.replace(node, replacement), second = second.replace(node, replacement))
    else -> this
}

fun DockNode.find(item: DockItem): DockNode? = when {
    item !in items -> null
    this is Split -> first.find(item) ?: second.find(item)
    else -> this
}

private fun DockNode.graft(moving: DockNode, target: DockTarget): DockNode? {
    if (this === EmptyDock) return moving
    if (target.side == Side.TAB) {
        if (this !is Tabs || moving !is Tabs) return null
        val combined = items.toMutableList()
        val at = items.indexOf(target.before).takeIf { it >= 0 } ?: items.size
        combined.addAll(at, moving.items)
        return Tabs(combined, moving.active)
    }
    val across = target.side == Side.LEFT || target.side == Side.RIGHT
    val start = target.side == Side.LEFT || target.side == Side.ABOVE
    // Dropping at the end of an existing strip extends it instead of turning the new strip across it.
    val stack = this is Rail && vertical != across
    val part = if (moving is Rail) moving.copy(vertical = if (stack) !across else across) else moving
    val fraction = when {
        DockItem.CANVAS !in items -> .5f
        !across && part is Tabs && part.active == DockItem.TIMELINE -> .32f
        else -> .25f
    }
    val adaptive = part is Rail || this is Rail || part.isBrushStrip
    return if (start) Split(across, part, this, fraction, adaptive)
    else Split(across, this, part, 1f - fraction, adaptive)
}

/** Only the removed leaf and its closest neighbours are needed to restore a panel. */
data class DockSlot(
    val leaf: DockNode,
    val bounds: DockRect?,
    val neighbours: List<DockItem> = emptyList(),
    val side: Side = Side.TAB,
    val ratio: Float = .5f,
    val index: Int = 0,
    val autoSize: Boolean = false,
) {
    val item = leaf.items.single()

    init {
        require(leaf is Rail || leaf is Tabs)
        require(item != DockItem.CANVAS && item !in neighbours && neighbours.distinct() == neighbours)
        require(ratio in 0.01f..0.99f && index in 0..neighbours.size)
        if (side == Side.TAB && neighbours.isNotEmpty()) {
            require(!item.toolbar && neighbours.none { it.toolbar })
        }
    }

    fun attachTo(node: DockNode): DockNode? = when (side) {
        Side.TAB -> {
            val before = neighbours.drop(index).firstOrNull { it in node.items }
            node.graft(leaf, DockTarget(node, side, before))
        }
        Side.LEFT -> Split(true, leaf, node, ratio, autoSize)
        Side.RIGHT -> Split(true, node, leaf, ratio, autoSize)
        Side.ABOVE -> Split(false, leaf, node, ratio, autoSize)
        Side.BELOW -> Split(false, node, leaf, ratio, autoSize)
    }
}

private fun DockNode.slotFor(item: DockItem, bounds: DockRect?): DockSlot {
    if (this is Split) {
        val firstChild = item in first.items
        val child = if (firstChild) first else second
        if (child is Split || child.items.size > 1) return child.slotFor(item, bounds)
        val other = if (firstChild) second else first
        val side = when {
            across -> if (firstChild) Side.LEFT else Side.RIGHT
            firstChild -> Side.ABOVE
            else -> Side.BELOW
        }
        return DockSlot(child, bounds, other.items, side, ratio, autoSize = autoSize)
    }
    return DockSlot(if (this is Rail) this else item.single(), bounds, items - item, index = items.indexOf(item))
}

private fun DockNode.smallestGroup(members: List<DockItem>): DockNode = when {
    this !is Split -> this
    first.items.containsAll(members) -> first.smallestGroup(members)
    second.items.containsAll(members) -> second.smallestGroup(members)
    else -> this
}

/** No transient detached state. A cancelled/invalid drop never removes its source. */
data class Workspace(
    val main: DockNode,
    val windows: List<DockWindow> = emptyList(),
    val locked: Boolean = false,
    val hidden: List<DockSlot> = emptyList(),
) {
    val items = main.items + windows.flatMap { it.root.items }

    init {
        require(DockItem.CANVAS in items)
        require(main.placeholders() <= 1 && windows.none { it.root.placeholders() != 0 })
        val all = items + hidden.map { it.item }
        require(all.size == all.distinct().size)
    }

    fun find(item: DockItem): DockNode? = main.find(item) ?: windows.firstNotNullOfOrNull { it.root.find(item) }

    fun visible(item: DockItem): Boolean = when (val node = find(item)) {
        is Tabs -> node.active == item
        is Rail -> true
        else -> false
    }

    private fun replace(node: DockNode, replacement: DockNode): Workspace = copy(
        main = main.replace(node, replacement),
        windows = windows.map { it.copy(root = it.root.replace(node, replacement)) },
    )

    private fun remove(items: List<DockItem>) = copy(
        main = main.without(items) ?: EmptyDock,
        windows = windows.mapNotNull { w -> w.root.without(items)?.let { w.copy(root = it) } },
    )

    fun hide(item: DockItem): Workspace {
        if (locked || item == DockItem.CANVAS || item !in items) return this
        val window = windows.find { item in it.root.items }
        val slot = (window?.root ?: main).slotFor(item, window?.bounds)
        return remove(listOf(item)).copy(hidden = hidden + slot)
    }

    private fun restore(slot: DockSlot): Workspace? {
        val anchor = slot.neighbours.firstOrNull { it in items } ?: return null
        val root = windows.find { anchor in it.root.items }?.root ?: main
        val target = if (slot.side == Side.TAB) {
            root.find(anchor) ?: return null
        } else {
            root.smallestGroup(slot.neighbours.filter { it in root.items })
        }
        val joined = slot.attachTo(target) ?: return null
        return replace(target, joined).raise(slot.item)
    }

    fun focus(item: DockItem): Workspace {
        val node = find(item)
        if (node == null) {
            if (locked) return this
            val slot = hidden.find { it.item == item }
            val base = if (slot == null) this else copy(hidden = hidden - slot)
            if (slot != null) base.restore(slot)?.let { return it }
            if (item == DockItem.TIMELINE && slot?.bounds == null) {
                // Split the canvas group only, leaving the tool rails and side editors at full height.
                val canvas = checkNotNull(base.find(DockItem.CANVAS))
                val split = checkNotNull(canvas.graft(item.single(), DockTarget(canvas, Side.BELOW)))
                return base.replace(canvas, split)
            }
            val offset = 64f + (windows.size % 8) * 28f
            val bounds = slot?.bounds ?: when (item) {
                DockItem.TOP -> DockRect(offset, offset, 440f, BAR_SIZE)
                DockItem.TOOLS, DockItem.SLIDERS -> DockRect(offset, offset, BAR_SIZE, 440f)
                DockItem.REFERENCE -> DockRect(offset, offset, 380f, 344f)
                DockItem.QUICK_ACTION -> DockRect(offset, offset, 266f, 228f)
                DockItem.QUICK_BRUSH -> DockRect(offset, offset, BRUSH_STRIP_SIZE, 336f)
                DockItem.QUICK_COLOR, DockItem.QUICK_OKLCH -> DockRect(offset, offset, 280f, 390f)
                DockItem.QUICK_LAYER -> DockRect(offset, offset, 212f, 400f)
                DockItem.MIXING -> DockRect(offset, offset, 330f, 364f)
                else -> DockRect(offset, offset, 320f, 480f)
            }
            return base.copy(windows = windows + DockWindow(slot?.leaf ?: item.single(), bounds))
        }
        val front = raise(item)
        return if (node is Tabs && node.active != item) front.replace(node, node.copy(active = item)) else front
    }

    fun raise(item: DockItem): Workspace {
        val win = windows.find { item in it.root.items } ?: return this
        return if (win == windows.last()) this else copy(windows = windows - win + win)
    }

    fun resize(win: DockWindow, bounds: DockRect): Workspace =
        if (locked) this else copy(windows = windows.map { if (it == win) it.copy(bounds = bounds) else it })

    fun divide(node: Split, ratio: Float): Workspace =
        if (locked || !ratio.isFinite()) this
        else replace(node, node.copy(ratio = ratio.coerceIn(0.01f, 0.99f), autoSize = false))

    fun withLanes(item: DockItem, lanes: Int): Workspace {
        val rail = find(item) as? Rail ?: return this
        if (locked || lanes !in 1..item.maxLanes) return this
        return replace(rail, rail.copy(lanes = lanes))
    }

    fun rotateBrushStrip(): Workspace {
        val win = windows.find { it.root.isBrushStrip } ?: return this
        val b = win.bounds
        // A pre-strip floating grid should also become compact when the user chooses an orientation.
        val thickness = minOf(b.w, b.h).takeIf { it < BRUSH_GRID_MIN } ?: BRUSH_STRIP_SIZE
        val rotated = if (b.h > b.w) b.copy(w = b.h, h = thickness) else b.copy(w = thickness, h = b.w)
        return resize(win, rotated)
    }

    fun rotate(rail: Rail): Workspace {
        if (locked) return this
        val win = windows.find { it.root == rail } ?: return this
        val b = win.bounds
        return resize(win, b.copy(w = b.h, h = b.w)).replace(rail, rail.copy(vertical = !rail.vertical))
    }

    fun move(source: DockNode, target: DockTarget?, bounds: DockRect): Workspace {
        if (locked || source.items.isEmpty() || source.placeholders() != 0) return this
        if (!items.containsAll(source.items)) return this
        val origin = main.find(source.items.first())
        val leaveSpace = target == null && DockItem.CANVAS in source.items && source == origin
        var root = if (leaveSpace) main.replace(source, EmptyDock) else main.without(source.items) ?: EmptyDock
        var floating = windows.mapNotNull { win ->
            win.root.without(source.items)?.let { win.copy(root = it) }
        }
        if (target == null) {
            floating = floating + DockWindow(source, bounds)
        } else {
            // Moving a tab within its group can change the destination during source removal.
            val dest = target.node.without(source.items) ?: return this
            val joined = dest.graft(source, target) ?: return this
            root = root.replace(dest, joined)
            floating = floating.map { it.copy(root = it.root.replace(dest, joined)) }
            if (DockItem.CANVAS in root.items) root = root.collapseEmpty()
        }
        val after = root.items + floating.flatMap { it.root.items }
        if (after.size != items.size || after.toSet() != items.toSet()) return this
        return copy(main = root, windows = floating)
    }

    companion object {
        fun default() = Workspace(
            Split(
                across = false,
                DockItem.TOP.single(),
                Split(
                    true,
                    Split(false, DockItem.TOOLS.single(), DockItem.SLIDERS.single(), autoSize = true),
                    Split(
                        true, DockItem.CANVAS.single(),
                        Split(false, DockItem.COLOR.single(), Tabs(listOf(DockItem.LAYERS, DockItem.BRUSH))),
                        0.74f,
                    ),
                    autoSize = true,
                ),
            ),
        )
    }
}
