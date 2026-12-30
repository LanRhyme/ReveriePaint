// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*

/** The host and attached mask share a row index but their lock controls address distinct targets. */
internal val StudioLayer.targetLocked get() = if (node.maskSelected) node.maskLocked else locked

internal fun StudioLayer.toggleTargetLock(index: Int): LayerEdit =
    if (node.maskSelected) LayerEdit.Node(index, NodeAction.LockMask, if (node.maskLocked) 0 else 1)
    else LayerEdit.Lock(index, !locked)

/** Branches are stored bottom-first. UI positions never cross the document boundary. */
internal fun StudioDocument.parent(index: Int): Int {
    val depth = layers[index].node.depth
    if (depth == 0) return -1
    return (index + 1..layers.lastIndex).firstOrNull { layers[it].node.depth < depth } ?: -1
}

internal fun StudioDocument.canEdit(index: Int): Boolean {
    var i = index
    while (i in layers.indices) {
        if (!layers[i].visible || layers[i].locked) return false
        i = parent(i)
    }
    return index in layers.indices
}

/** Only a drawing attempt should show a notice. Selecting, measuring and sampling remain available. */
fun StudioState.canDraw(erase: Boolean = false, tool: StudioTool? = null): Boolean {
    val layer = document.current ?: return false
    // Storyboard support layers isolate the shot on the first dab, even with manual keyframes.
    val timeline = animation.timeline
    val manual = timeline?.hasStoryboardBinding(document.active) == true ||
        (animation.manualKeyframes && timeline?.usesStoryboardCel(document.active) != true)
    if (manual && !layer.node.maskSelected && animation.beforeFirstKey(document)) {
        actions.show(Res.string.timeline_before_first, Res.drawable.ic_clock)
        return false
    }
    // Use the actual input tool. A pending shape can commit while another tool is selected.
    val liquify = tool == StudioTool.Liquify && !erase
    if (layer.targetsVector) {
        if (document.canDrawVector) return canStartVectorInk(tool, erase)
    } else if (liquify) {
        if (document.includesVectorTarget(markedLayerIds)) {
            actions.vectorInkRasterize(all = true)
            return false
        }
        document.forEachLiquifyTarget(markedLayerIds) { return true }
    } else if (document.editable && !(erase && layer.targetAlphaLocked)) return true
    val node = layer.node
    when {
        node.hasText && !node.maskSelected ->
            actions.show(Res.string.canvas_toast_text_not_drawable, Res.drawable.ic_text)
        node.group && !node.maskSelected && !liquify ->
            actions.show(Res.string.canvas_toast_group_not_drawable, Res.drawable.ic_folder)
        node.adjustment -> actions.show(Res.string.canvas_toast_filter_not_drawable, Res.drawable.ic_image_adjust)
        layer.isBackground || !document.unlocked(document.active) || (node.maskSelected && node.maskLocked) ->
            actions.show(Res.string.canvas_toast_layer_locked, Res.drawable.ic_lock)
        !document.canEdit(document.active) || (node.maskSelected && node.maskEnabled != true) ->
            actions.show(Res.string.canvas_toast_layer_hidden, Res.drawable.ic_eye_off)
        erase && layer.targetAlphaLocked -> actions.show(Res.string.layer_alpha_lock, Res.drawable.ic_lock)
        else -> actions.show(Res.string.layer_not_editable, Res.drawable.ic_image_adjust)
    }
    return false
}

/** Preserve swipes across panel dismissal, reordering and visibility changes, but never a lock or row change. */
internal fun StudioDocument.sameLayerMembership(other: StudioDocument): Boolean {
    if (layers === other.layers) return true
    if (layers.size != other.layers.size) return false
    val byId = layers.associateBy { it.id }
    return other.layers.all { row ->
        val previous = byId[row.id] ?: return@all false
        previous.locked == row.locked && previous.node.maskLocked == row.node.maskLocked
    }
}

/** Android includes the active row even if it was unmarked. The desktop stores children before parents. */
private inline fun StudioDocument.forEachPaintBranch(marked: Set<Long>, visit: (Int, Boolean) -> Unit) {
    if (active !in layers.indices) return
    var index = if (marked.isEmpty()) active else layers.lastIndex
    while (index >= 0) {
        val layer = layers[index]
        if (index != active && layer.id !in marked) {
            index--
            continue
        }
        // A selected group mask is one target. It never implicitly marks the group's children.
        val mask = layer.node.maskSelected
        val first = if (mask) index else firstChildOrSelf(index)
        for (i in index downTo first) visit(i, mask)
        if (marked.isEmpty()) return
        index = first - 1
    }
}

/** Never move only the paint in a mixed branch. A directly selected mask is an independent target. */
internal fun StudioDocument.includesVectorTarget(marked: Set<Long>): Boolean {
    forEachPaintBranch(marked) { index, mask ->
        if (!mask && layers[index].node.vector) return true
    }
    return false
}

/** The engine preserves alpha per host. Only the active row can contribute a mask instead of its paint. */
private inline fun StudioDocument.forEachLiquifyTarget(marked: Set<Long>, visit: (Int) -> Unit) {
    forEachPaintBranch(marked) { index, _ ->
        val layer = layers[index]
        val allowed = if (index == active) editable else layer.supportsPixelActions && canEdit(index)
        if (allowed) visit(index)
    }
}

fun StudioDocument.liquifyTargets(marked: Set<Long>): List<Int> = buildList {
    if (includesVectorTarget(marked)) return@buildList
    forEachLiquifyTarget(marked) { add(it) }
    reverse()
}

fun StudioState.liquifyTargets(): List<Int> = document.liquifyTargets(markedLayerIds)

fun StudioState.filterTargets(): List<Int> = paintTargets(transform = false)

fun StudioState.transformTargets(): List<Int> = paintTargets(transform = true)

private fun StudioState.paintTargets(transform: Boolean): List<Int> {
    val doc = document
    val current = doc.current ?: return emptyList()
    val marked = markedLayerIds
    if ((!current.node.group || current.node.maskSelected) && marked.isEmpty()) {
        // A single editable mask can move independently of its alpha-locked host.
        if (transform) return if (doc.editable && !current.targetAlphaLocked) listOf(doc.active) else emptyList()
        // Editing an adjustment changes its settings even when the effect is hidden.
        val filterable = if (current.node.adjustment) !current.node.maskSelected && doc.unlocked(doc.active)
        else current.supportsPixelActions && doc.canEdit(doc.active)
        return if (filterable) listOf(doc.active) else emptyList()
    }
    val targets = mutableListOf<Int>()
    var filterCandidates = 0
    var adjustment: Int? = null
    doc.forEachPaintBranch(marked) { i, mask ->
        val child = doc.layers[i]
        if (!mask && child.node.vector) return emptyList()
        // Android switches to the settings editor only for a single target. A mixed selection
        // must never rewrite the effect, even if its other layers have no editable pixels here.
        if (!transform && filterCandidates < 2 && !child.node.group && !child.isBackground &&
            !child.node.hasText && doc.unlocked(i)
        ) {
            filterCandidates++
            if (child.node.adjustment && !child.node.maskSelected) adjustment = i
        }
        if (child.supportsPixelActions && (!transform || !child.alphaLocked) && doc.canEdit(i)) {
            targets.add(i)
        }
    }
    if (filterCandidates == 1) adjustment?.let { return listOf(it) }
    targets.reverse()
    return targets
}

internal fun StudioDocument.firstChildOrSelf(index: Int): Int {
    var i = index
    while (i > 0 && layers[i - 1].node.depth > layers[index].node.depth) i--
    return i
}

internal fun StudioDocument.sibling(index: Int, up: Boolean): Int? {
    val depth = layers[index].node.depth
    if (!up) return (firstChildOrSelf(index) - 1).takeIf { it >= 0 && layers[it].node.depth == depth }
    val next = (index + 1..layers.lastIndex).firstOrNull { layers[it].node.depth <= depth }
    return next?.takeIf { layers[it].node.depth == depth }
}

// A pending draft can insert its own layer. Never redirect a destructive shortcut to it.
internal fun StudioState.layerShortcutReady(): Boolean =
    !busy && !editingText && !typography.active && !gradientDraft.active && !shape.active && !quickShape.active

internal fun StudioDocument.canToggleAlpha(index: Int, mode: LayerAlpha): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    if (layer.isBackground || layer.node.maskSelected || !unlocked(index)) return false
    return when (mode) {
        LayerAlpha.Clip -> sibling(index, false) != null
        LayerAlpha.Inherit -> index > 0 || layer.node.alpha == LayerAlpha.Inherit
        LayerAlpha.Normal -> false
    }
}

/** A disabled mask can still be managed. Its lock is independent of the host's alpha lock. */
private fun StudioDocument.canModifyMask(index: Int): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    return layer.supportsTransparencyMask && layer.node.hasMask && !layer.node.maskLocked && unlocked(index)
}

internal fun StudioDocument.canModifySelectedMask(index: Int): Boolean =
    canModifyMask(index) && layers[index].node.maskSelected

internal fun StudioDocument.canInsertAt(index: Int, aboveGroup: Boolean = false): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    val parent = if (layer.node.group && !aboveGroup) index else parent(index)
    return unlocked(parent) && (parent < 0 || layers[parent].node.depth < LayerNode.MAX_DEPTH)
}

/** A stroke style belongs to the paint host, even with a disabled or hidden mask. */
fun StudioDocument.canEditStroke(index: Int, layerId: Long): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    return index == active && layer.id == layerId && layer.supportsPaint && layer.node.stroke != null &&
        !layer.node.maskSelected && !layer.node.hasText && unlocked(index)
}

private fun StudioDocument.animatedSource(index: Int, timeline: RasterTimeline?): Boolean {
    if (timeline == null) return false
    val node = layers[index].node
    val source = if (node.kind == LayerKind.Clone) node.argument else index
    return index in timeline.motion || timeline.tracks.any { it.layer == source }
}

internal fun StudioDocument.canApplyMask(index: Int, timeline: RasterTimeline? = null): Boolean {
    if (!canModifySelectedMask(index) || timeline?.tracks?.any { it.layer == index } == true) return false
    val layer = layers[index]
    return layer.node.supportsPixelEdits && layer.node.maskEnabled == true && !layer.node.hasText && !layer.alphaLocked
}

/** A new sibling can read locked paint without writing to the protected layer. */
internal fun StudioDocument.canCopySelectionToNewLayer(): Boolean {
    val layer = current ?: return false
    if (selection == null) return false
    if (layer.targetsVector) return canDrawVector
    if (!layer.supportsPixelActions) return false
    if (!layer.locked) return canEdit(active)
    if (!layer.supportsPaint || !layer.visible) return false
    val group = parent(active)
    return group < 0 || canEdit(group)
}

/** Android's fillLayer can paint hidden targets and preserves alpha on alpha-locked layers. */
fun StudioDocument.canFillLayerForeground(): Boolean {
    val layer = current ?: return false
    if (layer.node.maskSelected) return canModifySelectedMask(active)
    return layer.supportsPixelActions && unlocked(active)
}

internal fun StudioState.canAttachSelection(): Boolean {
    val layer = document.current ?: return false
    return hasSelectionRoom && markedLayerIds.isEmpty() && !layer.isBackground && !layer.node.adjustment &&
        !layer.node.maskSelected && document.unlocked(document.active)
}

internal fun StudioDocument.markedIndices(ids: Set<Long>): Set<Int> =
    if (ids.isEmpty()) emptySet() else layers.indices.filterTo(mutableSetOf()) { layers[it].id in ids }

internal fun StudioDocument.moveSibling(index: Int, up: Boolean): LayerEdit.Move? {
    val row = layers.getOrNull(index) ?: return null
    if (row.isBackground || row.node.maskSelected || !unlocked(index)) return null
    return sibling(index, up)?.let { LayerEdit.Move(index, it) }
}

// Android walks the document indices, including groups. Frame navigation has separate filters.
fun StudioDocument.adjacentLayer(command: Command): Int? {
    if (active !in layers.indices) return null
    return when (command) {
        Command.PreviousLayer -> active - 1
        Command.NextLayer -> active + 1
        else -> return null
    }.takeIf { it in layers.indices }
}

val layerEditCommands = setOf(
    Command.NewGroup, Command.MoveLayerUp, Command.MoveLayerDown, Command.MoveLayerOut, Command.FlattenGroup,
    Command.ClipLayer, Command.InheritAlpha, Command.ToggleLayerVisibility, Command.ToggleLayerLock,
    Command.ToggleAlphaLock, Command.StampVisible, Command.AddMask, Command.InvertMask, Command.RemoveMask,
    Command.ApplyMask,
)

fun StudioState.layerShortcutEdit(command: Command, stampName: String = "", groupName: String = ""): LayerEdit? {
    if (!layerShortcutReady() || layerSliders.dragging) return null
    val doc = document
    val index = doc.active
    val layer = doc.current ?: return null
    val node = layer.node
    return when (command) {
        Command.NewGroup -> {
            val marked = doc.markedIndices(markedLayerIds)
            if (!hasLayerRoom || marked.size != markedLayerIds.size || !doc.canGroup(index, marked, above = false)) null
            else LayerEdit.Branches(index, marked.sorted(), NodeAction.Group, name = groupName)
        }
        Command.MoveLayerUp, Command.MoveLayerDown -> doc.moveSibling(index, command == Command.MoveLayerUp)
        Command.MoveLayerOut -> if (!node.maskSelected && node.depth > 0 && doc.unlocked(index)) {
            LayerEdit.Node(index, NodeAction.MoveOut)
        } else null
        Command.FlattenGroup -> if (doc.canFlatten(index, animation.timeline)) {
            LayerEdit.Node(index, NodeAction.FlattenGroup)
        } else null
        Command.ToggleLayerVisibility -> when {
            !node.maskSelected -> LayerEdit.Show(index, !layer.visible)
            doc.unlocked(index) -> LayerEdit.Node(index, NodeAction.EnableMask, if (node.maskEnabled == true) 0 else 1)
            else -> null
        }
        Command.ToggleLayerLock -> if (layer.isBackground) null else layer.toggleTargetLock(index)
        Command.ToggleAlphaLock -> if (layer.supportsPixelActions && doc.unlocked(index)) {
            LayerEdit.AlphaLock(index, !layer.alphaLocked)
        } else null
        Command.StampVisible -> if (hasLayerRoom && doc.canInsertAt(index)) {
            LayerEdit.Node(index, NodeAction.StampVisible, name = stampName)
        } else null
        Command.AddMask -> when {
            !layer.supportsTransparencyMask || node.maskSelected || !doc.unlocked(index) -> null
            node.hasMask -> LayerEdit.Node(index, NodeAction.SelectMask)
            !hasLayerRoom -> null
            else -> LayerEdit.Node(index, NodeAction.AddMask)
        }
        // Android resolves the attached mask from the host as well as from its own row.
        Command.InvertMask, Command.RemoveMask -> if (doc.canModifyMask(index)) {
            LayerEdit.Node(index, if (command == Command.InvertMask) NodeAction.InvertMask else NodeAction.RemoveMask)
        } else null
        Command.ClipLayer, Command.InheritAlpha -> {
            val mode = if (command == Command.ClipLayer) LayerAlpha.Clip else LayerAlpha.Inherit
            if (doc.canToggleAlpha(index, mode)) doc.toggleAlpha(index, mode) else null
        }
        Command.ApplyMask -> if (doc.canApplyMask(index, animation.timeline)) {
            LayerEdit.Node(index, NodeAction.ApplyMask)
        } else null
        else -> null
    }
}

internal fun StudioDocument.canDeleteCurrentTarget(): Boolean {
    val layer = current ?: return false
    if (layer.isBackground) return false
    if (layer.node.maskSelected) return canModifySelectedMask(active)
    return canDelete(active)
}

internal fun StudioDocument.canDelete(index: Int): Boolean = canDeleteSelection(setOf(index))

fun StudioDocument.canRasterize(index: Int, timeline: RasterTimeline? = null): Boolean {
    val node = layers.getOrNull(index)?.node ?: return false
    if (!node.rasterizable || node.maskSelected || animatedSource(index, timeline)) return false
    if (!node.adjustment) return unlocked(index)
    if (!canDelete(index)) return false
    // Match the native bake scope. Locked or hidden branches and siblings below the clip base are untouched.
    if (layers[index].opacity == 0) return true
    var base = index
    while (layers[base].node.alpha == LayerAlpha.Clip) base = sibling(base, false) ?: return false
    val limit = if (base == index) 0 else firstChildOrSelf(base)
    var i = index - 1
    while (i >= limit && layers[i].node.depth >= node.depth) {
        val layer = layers[i]
        if (animatedSource(i, timeline)) return false
        if (!layer.visible || layer.locked || layer.isBackground) i = firstChildOrSelf(i)
        else if (layer.node.hasText || layer.node.stroke != null || layer.node.vector) return false
        i--
    }
    return true
}

internal fun StudioDocument.ancestors(index: Int): Sequence<Int> =
    generateSequence(parent(index)) { parent(it) }.takeWhile { it >= 0 }

internal fun StudioDocument.unlocked(index: Int): Boolean =
    index == -1 || (index in layers.indices && !layers[index].locked && ancestors(index).none { layers[it].locked })

internal fun StudioDocument.branchHeight(index: Int): Int =
    (firstChildOrSelf(index)..index).maxOf { layers[it].node.depth } - layers[index].node.depth

internal fun StudioDocument.selectedBranches(indices: Set<Int>): Set<Int> =
    indices.flatMapTo(mutableSetOf()) { firstChildOrSelf(it)..it }

internal fun StudioDocument.canDeleteSelection(indices: Set<Int>): Boolean {
    if (indices.isEmpty() || indices.any { it !in layers.indices || !unlocked(it) }) return false
    val branch = selectedBranches(indices)
    return branch.size < layers.size && layers.indices.none {
        val node = layers[it].node
        if (it in branch) layers[it].locked || node.maskLocked
        else node.kind == LayerKind.Clone && node.argument in branch
    }
}

internal fun StudioDocument.canUngroup(index: Int, timeline: RasterTimeline? = null): Boolean {
    val target = layers.getOrNull(index)?.node ?: return false
    return target.group && !target.hasMask && target.panelJson == null && layers.size > 1 &&
        unlocked(index) && !animatedSource(index, timeline)
}

internal fun StudioDocument.canFlatten(index: Int, timeline: RasterTimeline? = null): Boolean {
    val target = layers.getOrNull(index)?.node ?: return false
    // Pass-through children can depend on pixels below their parent. Only isolated branches can be baked alone.
    if (!target.group || target.hasMask || target.passThrough || target.panelJson != null || !unlocked(index) ||
        animatedSource(index, timeline)
    ) return false
    val children = firstChildOrSelf(index) until index
    if (children.isEmpty()) return false
    return layers.indices.none { i ->
        val node = layers[i].node
        if (i in children) {
            layers[i].locked || node.maskLocked || node.hasText || node.vector || node.panelJson != null ||
                animatedSource(i, timeline)
        } else node.kind == LayerKind.Clone && node.argument in children
    }
}

internal fun StudioDocument.canGroup(index: Int, indices: Set<Int> = setOf(index), above: Boolean = true): Boolean {
    if (index !in layers.indices || indices.any { it !in layers.indices || !unlocked(it) }) return false
    // A selected parent already contains its selected descendants. Only the outermost roots gain a level.
    val roots = indices.filter { ancestors(it).none(indices::contains) }
    val covering = roots.firstOrNull { index in firstChildOrSelf(it)..it }
    val parent = when {
        covering != null -> parent(covering)
        layers[index].node.group && !above -> index
        else -> parent(index)
    }
    val depth = if (parent < 0) 0 else layers[parent].node.depth + 1
    return unlocked(parent) && depth <= LayerNode.MAX_DEPTH &&
        roots.all { depth + branchHeight(it) < LayerNode.MAX_DEPTH }
}

internal data class LayerGroupMoves(val targets: List<Int> = emptyList(), val parent: Int? = null)

/** Mirror editBranches: a marked group carries each descendant once, even if also marked. */
internal fun StudioDocument.groupMoves(indices: Set<Int>): LayerGroupMoves {
    if (indices.isEmpty() || indices.any { it !in layers.indices || !unlocked(it) }) return LayerGroupMoves()
    val roots = indices.filter { ancestors(it).none(indices::contains) }
    val branch = selectedBranches(indices)
    val height = roots.maxOf { branchHeight(it) }
    // Moving out is one insertion above the shared parent. Mixed parents have no unique boundary.
    val parent = roots.map { parent(it) }.distinct().singleOrNull()?.takeIf { it >= 0 }
    val targets = layers.indices.reversed().filter {
        layers[it].node.group && it !in branch && it != parent && unlocked(it) &&
            layers[it].node.depth + height < LayerNode.MAX_DEPTH
    }
    return LayerGroupMoves(targets, parent)
}

internal fun StudioDocument.groupTargets(index: Int): List<Int> = groupMoves(setOf(index)).targets

// Merge consumes both masks, including disabled ones. Each host must own editable, ordinary paint.
private fun StudioLayer.canMergePaint(): Boolean =
    supportsPaint && !node.hasText && !node.maskSelected && !node.maskLocked &&
        node.alpha == LayerAlpha.Normal && blend == LayerMode.Normal && visible && !locked && !alphaLocked

internal fun StudioDocument.canMergeDown(timeline: RasterTimeline? = null): Boolean {
    val upper = current ?: return false
    val lower = layers.getOrNull(active - 1) ?: return false
    if (animatedSource(active, timeline) || animatedSource(active - 1, timeline)) return false
    if (upper.node.depth != lower.node.depth || !upper.canMergePaint() || !lower.canMergePaint()) return false
    return canEdit(active) && sibling(active, true)?.let { layers[it].node.alpha } != LayerAlpha.Clip &&
        layers.none { it.node.kind == LayerKind.Clone && it.node.argument in active - 1..active }
}

internal data class LayerTreeRow(val index: Int, val hasNextSibling: Boolean, val openDepths: Set<Int>)

internal fun StudioDocument.visibleRows(collapsed: Set<Long>): List<LayerTreeRow> = buildList {
    var hiddenBelow = Int.MAX_VALUE
    val open = mutableSetOf<Int>()
    for (index in layers.indices.reversed()) {
        val layer = layers[index]
        val depth = layer.node.depth
        if (depth > hiddenBelow) continue
        hiddenBelow = if (layer.node.group && layer.id in collapsed) depth else Int.MAX_VALUE
        open.removeAll { it >= depth }
        val next = sibling(index, false) != null
        if (next) open.add(depth)
        add(LayerTreeRow(index, next, open.toSet()))
    }
}
