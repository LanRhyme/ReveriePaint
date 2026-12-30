// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.border
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerDragTarget
import com.reverie.paint.document.LayerDropPlacement
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.DefaultLayerName
import com.reverie.paint.document.isSelectionLabel
import com.reverie.paint.document.layerSelectionAfterSwipe
import com.reverie.paint.document.nextLayerNumber
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal fun StudioDocument.toggleAlpha(index: Int, mode: LayerAlpha): LayerEdit.Node {
    val next = if (layers[index].node.alpha == mode) LayerAlpha.Normal else mode
    return LayerEdit.Node(index, NodeAction.SetAlpha, next.code)
}

private data class RenameTarget(val index: Int, val mask: Boolean)

private enum class LayerPage { List, Details, Blend, Filters }

internal val desktopFilters = LayerAdjustment.entries.associateBy { it.id }

@Composable
fun StudioDocument.defaultGroupName(): String {
    val groupBase = stringResource(Res.string.layer_default_group)
    val number = remember(layers, groupBase) {
        nextLayerNumber(layers.map { it.name }, groupBase, DefaultLayerName.Group)
    }
    return if (number == 0) groupBase else stringResource(Res.string.layer_default_group_indexed, number)
}

@Composable
fun StudioLayers(state: StudioState, execute: (Command) -> Unit, onEdit: (LayerEdit) -> Unit) {
    StudioLayerPanel(state, execute, onEdit, closeQuickDetails = null)
}

@Composable
internal fun StudioLayerPanel(
    state: StudioState,
    execute: (Command) -> Unit,
    onEdit: (LayerEdit) -> Unit,
    closeQuickDetails: (() -> Unit)?,
    fromFilter: FilterLayerReturn? = null,
) {
    val doc = state.document
    val active = doc.active
    val current = doc.current ?: return
    val list = rememberLazyListState()
    var collapsed by remember { mutableStateOf(emptySet<Long>()) }
    val solo = state.flipbook.display.solo
    val retained = remember(doc.layers, solo) { solo?.let(doc::soloRows) }
    val rows = remember(doc.layers, collapsed) { doc.visibleRows(collapsed) }
    val groupName = doc.defaultGroupName()
    val above = current.node.group && current.id in collapsed
    val canInsert = !state.busy && state.hasLayerRoom && doc.canInsertAt(active, above)
    val marked = state.markedLayerIds
    val batch = remember(doc.layers, marked) { doc.markedIndices(marked) }
    val timeline = state.animation.timeline
    var askBatch by remember(doc, timeline, batch) { mutableStateOf(false) }
    val batchTitle = stringResource(Res.string.layer_batch_delete)
    var page by remember(current.id) {
        mutableStateOf(if (closeQuickDetails == null) LayerPage.List else LayerPage.Details)
    }
    var detailId by remember(current.id) { mutableStateOf(current.id) }
    if (fromFilter != null) LaunchedEffect(fromFilter) {
        detailId = fromFilter.detailId ?: current.id
        page = if (fromFilter.detailId != null) LayerPage.Details else LayerPage.List
    }
    // Only the filter library can open a child's settings while its group stays active.
    // Resolve the stable ID after each stack edit, including a reorder or an undo.
    val detailIndex = if (detailId == current.id) active else doc.layers.indexOfFirst { it.id == detailId }
    if (detailIndex < 0) {
        LaunchedEffect(detailId) {
            detailId = current.id
            page = LayerPage.List
        }
        return
    }
    var blendLayerId by remember(current.id) { mutableStateOf<Long?>(null) }
    var renameTarget by remember(doc.layers, active) { mutableStateOf<RenameTarget?>(null) }
    var removeId by remember(doc, timeline) { mutableStateOf<Long?>(null) }
    fun requestRemoval(index: Int) {
        if (state.busy || doc !== state.document || timeline !== state.animation.timeline ||
            !state.canRemoveLayer(index)
        ) return
        if (timeline != null && !state.deletesExposure(index)) state.confirmTrackDeletion(index)
        else removeId = doc.layers[index].id
    }
    var askRasterize by remember(doc.layers, active, timeline) { mutableStateOf(false) }
    fun canRasterizeCurrent(): Boolean {
        val latest = state.document
        return !state.busy && latest.active == active && latest.layers == doc.layers &&
            latest.canRasterize(active, state.animation.timeline)
    }
    fun rasterize() {
        if (!canRasterizeCurrent()) return
        if (current.targetsVector) state.requestVectorRasterization()
        else if (current.node.adjustment || current.node.stroke != null) askRasterize = true
        else {
            onEdit(LayerEdit.Node(active, NodeAction.Rasterize))
            if (current.node.hasText && page == LayerPage.Details) {
                if (closeQuickDetails != null) closeQuickDetails() else page = LayerPage.List
            }
        }
    }
    if (askRasterize) {
        val stroke = current.node.stroke != null
        RevoConfirmDialog(
            title = stringResource(
                if (stroke) Res.string.layer_stroke_rasterize else Res.string.layer_rasterize_dialog_title,
            ),
            message = stringResource(
                if (stroke) Res.string.layer_stroke_rasterize_desc else Res.string.layer_rasterize_dialog_desc,
            ),
            confirmText = stringResource(Res.string.layer_rasterize_confirm),
            cancelText = stringResource(Res.string.common_cancel),
            onConfirm = {
                askRasterize = false
                if (canRasterizeCurrent()) {
                    onEdit(LayerEdit.Node(active, NodeAction.Rasterize))
                    if (page == LayerPage.Details) {
                        if (closeQuickDetails != null) closeQuickDetails() else page = LayerPage.List
                    }
                }
            },
            onDismissRequest = { askRasterize = false },
        )
    }
    val renameTitle = stringResource(Res.string.rename_layer)
    renameTarget?.let { (renameIndex, mask) ->
        val target = doc.layers[renameIndex]
        val initial = if (mask) {
            target.node.maskName.ifBlank { stringResource(Res.string.layer_mask_row_label) }
        } else target.name
        NameDialog(
            state, renameTitle, initial, { renameTarget = null },
            { if (mask) isSelectionLabel(it, 1024) else it.isNotBlank() && it.length <= 1024 },
        ) { name ->
            renameTarget = null
            if (!state.busy && state.document == doc && name != initial) {
                if (mask) onEdit(LayerEdit.Node(renameIndex, NodeAction.RenameMask, name = name))
                else onEdit(LayerEdit.Rename(renameIndex, name))
            }
        }
    }
    if (askBatch && batch.isNotEmpty()) {
        RevoConfirmDialog(
            batchTitle, state.trackDeletionMessage(batch),
            stringResource(if (timeline == null) Res.string.delete_layer else Res.string.timeline_delete_tracks),
            stringResource(Res.string.cancel),
            onConfirm = {
                askBatch = false
                if (!state.busy && state.document === doc && timeline === state.animation.timeline &&
                    state.markedLayerIds == marked && state.canDeleteBranches(batch)
                ) {
                    onEdit(LayerEdit.Branches(active, batch.sorted(), NodeAction.DeleteBranches))
                }
            }, onDismissRequest = { askBatch = false }, isDestructive = true,
        )
    }
    val removeIndex = removeId?.let { id -> doc.layers.indexOfFirst { it.id == id } } ?: -1
    if (removeIndex in doc.layers.indices) {
        val label = stringResource(state.deleteLabel(removeIndex, Res.string.delete_layer))
        RevoConfirmDialog(
            label, state.layerDeletionMessage(removeIndex), label, stringResource(Res.string.cancel),
            onConfirm = {
                removeId = null
                if (!state.busy && state.document === doc && timeline === state.animation.timeline &&
                    state.canRemoveLayer(removeIndex) && (timeline == null || state.deletesExposure(removeIndex))
                ) onEdit(LayerEdit.Remove(removeIndex))
            }, onDismissRequest = { removeId = null }, isDestructive = true,
        )
    }

    val blendIndex = blendLayerId?.let { id -> doc.layers.indexOfFirst { it.id == id } } ?: detailIndex
    if (page == LayerPage.Blend && doc.layers.getOrNull(blendIndex)?.isBackground == false) {
        val layer = doc.layers[blendIndex]
        val desktopModes = remember(state.layerBlendModes) { state.layerBlendModes.associateBy { it.menuId } }
        PaintingBlendModes(
            stringResource(Res.string.style_blend), stringResource(Res.string.common_back), layer.blend.id,
            onBack = { page = if (blendLayerId != null) LayerPage.List else LayerPage.Details },
            categoryTitle = { stringResource(it) },
            modeTitle = { stringResource(desktopModes.getValue(it).title) },
            applyMode = {
                val mode = desktopModes.getValue(it)
                if (!state.busy && mode != layer.blend) onEdit(LayerEdit.Blend(blendIndex, mode))
            },
            supported = desktopModes.keys,
        )
        return
    }
    val filter = LocalLayerFilter.current
    if (page == LayerPage.Filters && filter != null) {
        val prefix = stringResource(Res.string.layer_tag_filter_prefix)
        PaintingFilterLibrary(
            available = desktopFilters.keys,
            onBack = { page = LayerPage.List },
            onSelectFilter = { id, name ->
                if (canInsert) {
                    val action = if (above) NodeAction.AddAdjustmentAbove else NodeAction.AddAdjustment
                    val preset = desktopFilters.getValue(id)
                    filter(
                        LayerEdit.Node(active, action, preset.encode(), prefix + name, LayerMapping.defaultFor(preset)),
                    )
                }
            },
            inputGuard = {
                DisposableEffect(state) {
                    state.editingText = true
                    onDispose { state.editingText = false }
                }
            },
        )
        return
    }
    if (page == LayerPage.Details) {
        val detail = doc.layers[detailIndex]
        StudioLayerDetails(
            state, detail, detailIndex, onEdit, execute, closeQuickDetails ?: {
                detailId = current.id
                page = LayerPage.List
            },
            { blendLayerId = null; page = LayerPage.Blend },
            { renameTarget = RenameTarget(detailIndex, detail.node.maskSelected) }, { requestRemoval(detailIndex) },
            rasterize = { if (detailIndex == active) rasterize() },
        )
        return
    }
    val parents = remember(doc.layers, active) { doc.ancestors(active).map { doc.layers[it].id }.toSet() }
    LaunchedEffect(current.id, active, parents) {
        val expanded = collapsed - parents
        val at = doc.visibleRows(expanded).indexOfFirst { it.index == active }
        collapsed = expanded
        if (at >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.requestScrollToItem(at)
    }
    val popup = !state.studio && state.panelVisible(DockItem.LAYERS)
    Column(if (popup) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
        PaintingLayerToolbar(
            addEnabled = canInsert,
            groupEnabled = !state.busy && state.hasLayerRoom && doc.canGroup(active, batch, above),
            batchDelete = batch.isNotEmpty(),
            onAdd = {
                if (above) onEdit(LayerEdit.Node(active, NodeAction.AddPaintAbove))
                else execute(Command.AddLayer)
            },
            onGroup = { onEdit(LayerEdit.Branches(active, batch.sorted(), NodeAction.Group, above, groupName)) },
            more = {
                LayerOptions(
                    state, active, above, canInsert,
                    { renameTarget = RenameTarget(active, current.node.maskSelected) }, { requestRemoval(active) },
                    onEdit, execute, batch, askBatch = { askBatch = true }, rasterize = ::rasterize,
                    openFilters = if (filter == null) null else ({ page = LayerPage.Filters }),
                )
            },
            properties = {
                val host = !current.node.maskSelected
                val unlocked = host && !state.busy && doc.unlocked(active)
                PaintingLayerPropertyButtons(
                    locked = current.targetLocked,
                    alphaLocked = current.targetAlphaLocked,
                    clipped = host && current.node.alpha == LayerAlpha.Clip,
                    inherited = host && current.node.alpha == LayerAlpha.Inherit,
                    canMerge = state.available(Command.MergeDown),
                    canLock = !state.busy && !current.isBackground,
                    canLockAlpha = unlocked && current.supportsHostPixelActions,
                    canSetAlpha = !state.busy && doc.canToggleAlpha(
                        active, if (state.layerHeaderInheritAlpha) LayerAlpha.Inherit else LayerAlpha.Clip,
                    ),
                    useInherit = state.layerHeaderInheritAlpha,
                    canDeleteBatch = !state.busy && state.canDeleteBranches(batch),
                    merge = { execute(Command.MergeDown) },
                    maskAction = if (host) null else ({
                        PaintingLayerButton(
                            painterResource(Res.drawable.ic_solo), stringResource(Res.string.layer_solo_mask),
                            state.available(Command.SoloLayer), solo?.id == current.id && solo.mask,
                        ) { execute(Command.SoloLayer) }
                    }),
                    toggleLock = { onEdit(current.toggleTargetLock(active)) },
                    toggleLockAlpha = { onEdit(LayerEdit.AlphaLock(active, !current.alphaLocked)) },
                    toggleClip = { onEdit(doc.toggleAlpha(active, LayerAlpha.Clip)) },
                    toggleInherit = { onEdit(doc.toggleAlpha(active, LayerAlpha.Inherit)) },
                    deleteBatch = if (batch.isNotEmpty()) ({ askBatch = true }) else null,
                )
            },
        )
        state.remainingPaintLayers?.let { remaining ->
            val label = if (remaining == 0) stringResource(Res.string.layer_capacity_full)
            else stringResource(Res.string.layer_capacity_remaining, remaining)
            Text(
                label, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                fontSize = 11.sp, lineHeight = 15.sp, color = RevoTheme.colors.subText,
            )
        }
        Spacer(Modifier.height(4.dp))
        StudioLayerList(
            doc, rows, !state.busy, list, onEdit, Modifier.weight(1f, fill = !popup), batch,
            toggle = { index ->
                val next = layerSelectionAfterSwipe(batch, active, index, doc.unlocked(active))
                state.markedLayerIds = next.mapTo(mutableSetOf()) { doc.layers[it].id }
            },
            clearBatch = { state.markedLayerIds = emptySet() },
        ) { drag, swipe ->
            LazyColumn(Modifier.fillMaxWidth(), state = list) {
                items(rows.size, key = { doc.layers[rows[it].index].id }) { reverse ->
                    val row = rows[reverse]
                    val index = row.index
                    val id = doc.layers[index].id
                    StudioLayerSwipeRow(
                        state, index, swipe, batch, onEdit,
                        remove = {
                            if (index in batch && (batch.size > 1 || timeline != null)) askBatch = true
                            else requestRemoval(index)
                        },
                    ) {
                        StudioLayerRow(
                            state, doc.layers[index], index, index == active, !state.busy, onEdit,
                            row, id in collapsed, onCollapse = {
                                collapsed = if (id in collapsed) collapsed - id else collapsed + id
                            },
                            visible = doc.ancestors(index).all { doc.layers[it].visible },
                            onMask = {
                                state.markedLayerIds = emptySet()
                                if (doc.layers[index].node.maskSelected) page = LayerPage.Details
                                else onEdit(LayerEdit.Node(index, NodeAction.SelectMask))
                            },
                            rowHeight = state.appearance.layerHeight,
                            solo = solo?.id == id,
                            dimmed = retained != null && index !in retained,
                            dragging = drag?.contains(index) == true,
                            marked = index in batch,
                            onClick = {
                                if (batch.isEmpty() && index == active && !current.node.maskSelected) {
                                    page = LayerPage.Details
                                }
                                state.markedLayerIds = emptySet()
                                if (index != active || current.node.maskSelected) onEdit(LayerEdit.Select(index))
                            },
                            target = drag?.target,
                            onRename = { renameTarget = RenameTarget(index, false) },
                            onBlend = {
                                blendLayerId = doc.layers[index].id
                                page = LayerPage.Blend
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LayerOptions(
    state: StudioState, index: Int, above: Boolean, canInsert: Boolean,
    rename: () -> Unit, remove: () -> Unit, edit: (LayerEdit) -> Unit, execute: (Command) -> Unit,
    batch: Set<Int>, askBatch: () -> Unit, openFilters: (() -> Unit)?, rasterize: () -> Unit,
) {
    val doc = state.document
    var open by remember(doc.layers, index, batch) { mutableStateOf(false) }
    val targetId = doc.layers[index].id
    var showComps by remember(targetId) { mutableStateOf(false) }
    if (showComps) {
        StudioLayerComps(state, dismiss = { showComps = false }) { change ->
            if (state.document.current?.id == targetId && state.canUseLayerComps()) {
                edit(LayerEdit.Composition(index, change))
                if (change is CompEdit.Apply) showComps = false
            }
        }
    }
    var pickGroup by remember(doc.layers, batch) { mutableStateOf(false) }
    val groups = remember(doc.layers, batch) { doc.groupMoves(batch) }
    fun move(target: Int, action: NodeAction) {
        if (!state.busy && state.document.layers == doc.layers) {
            edit(LayerEdit.Branches(target, batch.sorted(), action))
        }
    }
    if (pickGroup) {
        PaintingMoveToGroupDialog(
            groups.targets, index = { it },
            name = { target ->
                val path = doc.ancestors(target).toList().asReversed() + target
                path.joinToString(" › ") { doc.layers[it].name }
            },
            onSelectGroup = { target ->
                pickGroup = false
                if (target in groups.targets) move(target, NodeAction.MoveInto)
            },
            onDismiss = { pickGroup = false },
        )
    }
    Box {
        PaintingLayerButton(
            painterResource(Res.drawable.ic_layers), stringResource(Res.string.layer_more_types), !state.busy, open,
        ) { open = true }
        val layer = doc.layers[index]
        val fill = stringResource(Res.string.layer_default_fill)
        val number = remember(doc.layers, fill) {
            nextLayerNumber(doc.layers.map { it.name }, fill, DefaultLayerName.Fill)
        }
        val name = if (number == 0) fill else stringResource(Res.string.layer_default_fill_indexed, number)
        val addFill = if (above) NodeAction.AddFillAbove else NodeAction.AddFill
        val stroke = stringResource(Res.string.layer_default_stroke)
        val strokeNumber = remember(doc.layers, stroke) {
            nextLayerNumber(doc.layers.map { it.name }, stroke, DefaultLayerName.Stroke)
        }
        val strokeName = if (strokeNumber == 0) stroke
        else stringResource(Res.string.layer_default_stroke_indexed, strokeNumber)
        val addStroke = if (above) NodeAction.AddStrokeAbove else NodeAction.AddStroke
        val vectorName = stringResource(Res.string.layer_type_vector)
        val addVector = if (above) NodeAction.AddVectorAbove else NodeAction.AddVector
        val stamp = if (above) NodeAction.StampVisibleAbove else NodeAction.StampVisible
        val stampName = stringResource(Res.string.layer_default_stamp)
        val clone = stringResource(Res.string.layer_clone)
        val ink = state.color.toArgb()
        val unlocked = doc.unlocked(index)
        fun apply(change: LayerEdit) {
            open = false
            edit(change)
        }
        fun addLayer(action: NodeAction, label: String) {
            if (canInsert && state.document === doc && !state.busy) {
                edit(LayerEdit.Node(index, action, name = label))
            }
        }
        val up = doc.moveSibling(index, true)
        val down = doc.moveSibling(index, false)
        PaintingLayerMenu(
            expanded = open,
            dismiss = { open = false },
            canInsert = canInsert,
            canImport = state.available(Command.ImportLayer),
            compositions = if (batch.isEmpty() && !layer.node.maskSelected && state.canUseLayerComps()) {
                { showComps = true }
            } else null,
            addFill = { edit(LayerEdit.Node(index, addFill, ink, name)) },
            addFilter = openFilters,
            addVector = { addLayer(addVector, vectorName) },
            addStroke = { addLayer(addStroke, strokeName) },
            addMask = if (state.hasLayerRoom && unlocked && layer.supportsTransparencyMask && !layer.node.hasMask) ({
                edit(LayerEdit.Node(index, NodeAction.AddMask))
            }) else null,
            addSelectionMask = if (state.canAttachSelection()) ({
                state.activate(Command.AddSelectionMask, execute)
            }) else null,
            stampVisible = { edit(LayerEdit.Node(index, stamp, name = stampName)) },
            importImage = { execute(Command.ImportLayer) },
            extraTypes = {
                if (layer.node.paint && !layer.node.maskSelected) {
                    RevoDropdownMenuItem(
                        clone, enabled = state.hasLayerRoom && doc.unlocked(doc.parent(index)),
                        onClick = { apply(LayerEdit.Node(index, NodeAction.Clone, name = clone)) },
                    )
                }
            },
            extraActionsFirst = batch.isNotEmpty(),
            extraActions = {
                if (batch.isNotEmpty()) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_batch_move_into_group),
                        enabled = !state.busy && groups.targets.isNotEmpty(),
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_folder_in), null, Modifier.size(18.dp)) },
                        onClick = { open = false; pickGroup = true },
                    )
                    groups.parent?.let { parent ->
                        RevoDropdownMenuItem(
                            stringResource(Res.string.layer_batch_move_out_group), enabled = !state.busy,
                            leadingIcon = {
                                Icon(painterResource(Res.drawable.ic_folder_out), null, Modifier.size(18.dp))
                            },
                            onClick = { open = false; move(parent, NodeAction.MoveAbove) },
                        )
                    }
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_batch_delete),
                        enabled = !state.busy && state.canDeleteBranches(batch),
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp)) },
                        onClick = { open = false; askBatch() },
                    )
                    if (state.protectsLastTrack(batch)) LastTrackHint()
                    return@PaintingLayerMenu
                }
                if (state.savedSelections.items.any { it.hostId == layer.id }) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.selection_history_title), enabled = !state.busy,
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_select), null, Modifier.size(18.dp)) },
                        onClick = { open = false; state.savedSelections.open = true },
                    )
                }
                if (layer.node.maskSelected) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_op_rename), onClick = { open = false; rename() },
                    )
                    RevoDropdownMenuItem(
                        stringResource(
                            if (layer.node.maskLocked) Res.string.layer_unlock else Res.string.layer_op_lock_layer,
                        ),
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_lock), null, Modifier.size(18.dp)) },
                        onClick = { apply(layer.toggleTargetLock(index)) },
                    )
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_op_remove_mask), enabled = !state.busy && doc.canModifySelectedMask(index),
                        leadingIcon = { Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp)) },
                        onClick = { apply(LayerEdit.Node(index, NodeAction.RemoveMask)) },
                    )
                    return@PaintingLayerMenu
                }
                RevoDropdownMenuItem(
                    stringResource(Command.Duplicate.title), enabled = state.available(Command.Duplicate),
                    leadingIcon = { Icon(painterResource(Res.drawable.ic_copy), null, Modifier.size(18.dp)) },
                    onClick = { open = false; execute(Command.Duplicate) },
                )
                if (!layer.isBackground) {
                    RevoDropdownMenuItem(stringResource(Res.string.rename_layer), onClick = { open = false; rename() })
                }
                RevoDropdownMenuItem(
                    stringResource(state.deleteLabel(index, Res.string.delete_layer)),
                    enabled = !state.busy && state.canRemoveLayer(index),
                    leadingIcon = { Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp)) },
                    onClick = { open = false; remove() },
                )
                if (!state.deletesExposure(index) && state.protectsLastTrack(setOf(index))) LastTrackHint()
                RevoDropdownMenuItem(
                    stringResource(Res.string.layer_up), enabled = up != null,
                    onClick = { up?.let(::apply) },
                )
                RevoDropdownMenuItem(
                    stringResource(Res.string.layer_down), enabled = down != null,
                    onClick = { down?.let(::apply) },
                )
                if (layer.node.group) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_ungroup),
                        enabled = !state.busy && doc.canUngroup(index, state.animation.timeline),
                        onClick = { apply(LayerEdit.Node(index, NodeAction.Ungroup)) },
                    )
                }
                if (layer.node.depth > 0) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_op_move_out_group), enabled = unlocked,
                        onClick = { apply(LayerEdit.Node(index, NodeAction.MoveOut)) },
                    )
                }
                for (target in doc.groupTargets(index)) {
                    val move = stringResource(Res.string.layer_op_move_into_group)
                    RevoDropdownMenuItem(
                        "$move · ${doc.layers[target].name}", enabled = unlocked,
                        onClick = { apply(LayerEdit.Node(index, NodeAction.MoveInto, target)) },
                    )
                }
                if (layer.node.fill) {
                    RevoDropdownMenuItem(
                        stringResource(Res.string.layer_set_fill_ink), enabled = unlocked,
                        onClick = {
                            // The mask and its host share an ID. Ignore a menu action from the previous target.
                            if (!state.busy && state.document === doc) {
                                apply(LayerEdit.Node(index, NodeAction.SetFill, ink))
                            }
                        },
                    )
                }
                if (layer.node.rasterizable) {
                    RevoDropdownMenuItem(
                        stringResource(layer.rasterizeLabel),
                        enabled = !state.busy && doc.canRasterize(index, state.animation.timeline),
                        onClick = { open = false; rasterize() },
                    )
                }
            },
        )
    }
}

private val StudioLayer.rasterizeLabel get() = when {
    node.stroke != null -> Res.string.layer_stroke_rasterize
    node.vector -> Res.string.layer_vector_rasterize
    else -> Res.string.layer_op_rasterize
}

@Composable
private fun StudioLayerRow(
    state: StudioState, layer: StudioLayer, index: Int, selected: Boolean, enabled: Boolean, edit: (LayerEdit) -> Unit,
    row: LayerTreeRow, collapsed: Boolean, onCollapse: () -> Unit,
    visible: Boolean, dragging: Boolean, target: LayerDragTarget?, onRename: () -> Unit, solo: Boolean,
    marked: Boolean, onClick: () -> Unit, onBlend: () -> Unit, onMask: () -> Unit,
    rowHeight: Int, dimmed: Boolean,
) {
    val colors = RevoTheme.colors
    val inside = target?.placement == LayerDropPlacement.INSIDE && target.anchorIndex == index
    val parent = target?.parentGroupIndex == index && !inside
    val background = layerRowBackground(
        layer.colorLabel, colors.accent, selected, multiSelected = marked,
        dragging = dragging, insideGroup = inside, parentGroup = parent,
    )
    val border = if (layer.colorLabel in 1..8) layerLabelColor(layer.colorLabel) else colors.accent
    Box(
        Modifier.fillMaxWidth().height(rowHeight.dp).alpha(if (dragging || dimmed) .35f else 1f)
            .then(if (inside) Modifier.border(2.dp, border) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        LayerSelection(background, colors.accent, selected && !dragging)
        PaintingLayerRow(Modifier.fillMaxSize().padding(end = 6.dp)) {
            PaintingLayerVisibility(layer.visible, visible, enabled) { edit(LayerEdit.Show(index, !layer.visible)) }
            PaintingLayerGuides(layer.node.depth, row.hasNextSibling, row.openDepths, parent)
            val highlight = selected && layer.node.hasMask && !layer.node.maskSelected
            PaintingLayerThumbnail(if (highlight) colors.accent else colors.hairline, highlight) {
                if (layer.node.adjustment) PaintingFilterIcon(thumbnail = true)
                else if (layer.preview != null) PaintingLayerImage(layer.preview)
                else if (layer.node.group) PaintingGroupThumbnail()
            }
            if (layer.node.hasMask) {
                PaintingMaskThumbnail(
                    layer.maskPreview, layer.node.maskSelected, layer.node.maskEnabled == true, enabled, onMask,
                )
            }
            if (layer.node.group) {
                PaintingGroupChevron(collapsed, onCollapse, if (parent) colors.accent else colors.subText)
            }
            PaintingLayerCaption(
                layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (index + 1) },
                selected, Modifier.weight(1f),
                badges = {
                    PaintingLayerAlphaBadge(
                        layer.node.alpha == LayerAlpha.Clip, layer.node.alpha == LayerAlpha.Inherit,
                    )
                    PaintingLayerTypeIcon(layer.node.kind, stroke = layer.node.stroke != null)
                    if (layer.node.hasText) PaintingTextLayerBadge(layer.node.textItems.size)
                },
                nameModifier = if (enabled && !layer.isBackground) {
                    Modifier.layerNameGesture(layer.id, selected, onClick, onRename)
                } else Modifier,
            ) {
                when (layer.node.kind) {
                    LayerKind.Fill, LayerKind.Pattern, LayerKind.PaintedFill ->
                        PaintingLayerTypeTag(stringResource(Res.string.layer_tag_fill_prefix))
                    LayerKind.Adjustment -> PaintingLayerTypeTag(stringResource(Res.string.layer_tag_filter_prefix))
                    LayerKind.Clone -> PaintingLayerTypeTag(stringResource(Res.string.layer_clone))
                    LayerKind.Vector -> PaintingLayerTypeTag(stringResource(Res.string.layer_tag_vector_prefix))
                    LayerKind.Paint -> if (layer.node.stroke != null) {
                        PaintingLayerTypeTag(stringResource(Res.string.layer_tag_stroke_prefix))
                    }
                    else -> Unit
                }
                LayerOpacity(state, layer, index, edit)
                if (layer.blend != LayerMode.Normal) {
                    LayerAttributeChip(
                        stringResource(layer.blend.title), stringResource(Res.string.style_blend),
                        modified = true, onClick = onBlend.takeUnless { layer.isBackground },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            PaintingLayerStatus(
                selected = selected,
                solo = solo,
                clipped = layer.node.alpha == LayerAlpha.Clip,
                inherited = layer.node.alpha == LayerAlpha.Inherit,
                alphaLocked = layer.targetAlphaLocked,
                locked = layer.targetLocked,
                reference = layer.isReference,
                unlock = if (enabled && !layer.isBackground) ({ edit(layer.toggleTargetLock(index)) }) else null,
            )
        }
    }
}

@Composable
private fun LayerOpacity(state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit) {
    val mask = layer.node.maskSelected
    var open by remember(layer.id, index, mask) { mutableStateOf(false) }
    val title = stringResource(if (mask) Res.string.layer_mask_opacity else Res.string.style_layer_opacity)
    if (layer.isBackground || (mask && !state.document.canEditMaskOpacity(index))) {
        LayerOpacityChip(layer.targetOpacity.opacityPercent(), title)
        return
    }
    Box {
        LayerSliderControl(state, index, layer, edit, inline = true) { control ->
            LayerOpacityChip(
                control.value.opacityPercent(), title,
                control.contactModifier.clickable(enabled = !state.busy) { open = true },
                scrub = control.scrub.takeUnless { state.busy }, livePreview = false,
            )
        }
        RevoDropdownMenu(open, { open = false }, minWidth = 214.dp) {
            LayerSliderControl(state, index, layer, edit, enabled = open) { control ->
                RevoQuickSlider(
                    control.value / 255f, control::change, title, "${control.value.opacityPercent()}%",
                    modifier = Modifier.padding(10.dp).width(190.dp).height(28.dp).then(control.contactModifier),
                    enabled = !state.busy && open,
                    onValueChangeFinished = control::finish,
                )
            }
        }
    }
}

@Composable
private fun StudioLayerPattern(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit,
) {
    val library = state.sampling.patterns ?: return
    val document = state.document
    val enabled = !state.busy && document.active == index && document.canEdit(index)
    var open by remember(document, enabled, library) { mutableStateOf(false) }
    RevoTextButton(
        onClick = { open = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        enabled = enabled,
    ) {
        Text(stringResource(Res.string.pattern_layer_choose))
    }
    if (open && enabled) {
        DisposableEffect(Unit) { onDispose { open = false } }
        PaintingFillPatternPicker(
            library = library,
            onSelect = { tile ->
                // The file chooser and scale operation may finish after a layer or document switch.
                if (open && !state.busy && state.document === document && state.sampling.patterns === library &&
                    document.active == index && document.current?.id == layer.id && document.canEdit(index)
                ) {
                    edit(LayerEdit.Pattern(index, layer.id, tile))
                }
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun StudioLayerColor(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit,
) {
    val background = layer.isBackground
    val original = when {
        background -> layer.backgroundColor ?: return
        layer.node.kind == LayerKind.Fill -> layer.node.argument
        layer.node.kind == LayerKind.PaintedFill -> layer.paintedFillColor ?: layer.node.argument
        layer.node.kind == LayerKind.Pattern -> layer.node.generatorColor ?: Color.White.toArgb()
        else -> return
    }
    val color = Color(original)
    val enabled = !state.busy && (background || state.document.unlocked(index))
    var picking by remember(layer, index, enabled) { mutableStateOf(false) }
    if (background) PaintingLayerBackgroundColor(color, enabled) { picking = true }
    else PaintingLayerFillColor(color, enabled) { picking = true }
    if (picking) {
        val title = if (background) Res.string.layer_bg_set_dialog_title else Res.string.layer_fill_select_title
        StudioColorPicker(
            state, stringResource(title), color,
            onConfirm = { chosen ->
                val argb = chosen.toArgb()
                val current = state.document
                // Confirming the displayed color also replaces a pattern or painted pixels with a solid fill.
                val changed = argb != original ||
                    (!background && layer.node.kind != LayerKind.Fill && layer.node.generatorColor == null)
                if (!state.busy && current.active == index && current.current == layer &&
                    (background || current.unlocked(index)) && changed
                ) {
                    val action = if (background) NodeAction.SetBackground else NodeAction.SetFill
                    edit(LayerEdit.Node(index, action, argb))
                }
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun LayerOpacityDetails(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit, enabled: Boolean,
) {
    val doc = state.document
    val mask = layer.node.maskSelected
    LayerSliderControl(state, index, layer, edit, enabled = enabled) { control ->
        PaintingLayerOpacity(
            stringResource(if (mask) Res.string.layer_mask_opacity else Res.string.layer_opacity),
            control.value / 255f, control::change, control::finish, enabled, sliderModifier = control.contactModifier,
        ) {
            PaintingLayerOpacityReadout(control.value / 255f, enabled) {
                val value = (it * 255).roundToInt()
                if (enabled && !state.busy && state.document === doc && value != layer.targetOpacity) {
                    edit(LayerEdit.Opacity(index, value, mask))
                }
            }
        }
    }
}

@Composable
private fun StudioLayerDetails(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit,
    execute: (Command) -> Unit, back: () -> Unit, blend: () -> Unit, rename: () -> Unit, remove: () -> Unit,
    rasterize: () -> Unit,
) {
    val enabled = !state.busy
    val doc = state.document
    val unlocked = enabled && doc.unlocked(index)
    val targets = remember(doc.layers, index) { doc.groupTargets(index) }
    val target = remember(doc, index) { if (doc.active == index) doc else doc.copy(active = index) }
    fun action(command: Command) {
        if (!state.busy && state.document === doc) edit(LayerEdit.Action(index, layer.id, command))
    }
    var groupPicker by remember(layer.id) { mutableStateOf(false) }
    if (groupPicker) {
        PaintingMoveToGroupDialog(
            targets, index = { it }, name = { doc.layers[it].name },
            onSelectGroup = { target ->
                groupPicker = false
                if (unlocked) edit(LayerEdit.Node(index, NodeAction.MoveInto, target))
            },
            onDismiss = { groupPicker = false },
        )
    }
    val selection: @Composable () -> Unit = {
        PaintingLayerSelectionAction(
            hasSelection = doc.selection != null,
            enabled = enabled && !layer.node.adjustment,
            group = layer.node.group && !layer.node.maskSelected,
        ) { mode ->
            edit(LayerEdit.FromLayer(index, mode))
            back()
            if (!state.studio && state.overlay == DockItem.LAYERS) state.showPanel(DockItem.LAYERS, false)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val title = if (layer.isBackground) Res.string.layer_bg_settings_title else Res.string.layer_settings_title
        PaintingLayerHeading(stringResource(title), stringResource(Res.string.common_back), back)
        if (layer.node.maskSelected) {
            val visible = layer.node.maskEnabled == true
            val editable = enabled && doc.canModifySelectedMask(index)
            val solo = state.flipbook.display.solo
            PaintingLayerToggle(
                painterResource(Res.drawable.ic_solo), stringResource(Res.string.layer_solo_mask),
                solo?.id == layer.id && solo.mask, index == doc.active && state.available(Command.SoloLayer),
            ) { execute(Command.SoloLayer) }
            LayerOpacityDetails(state, layer, index, edit, enabled && doc.canEditMaskOpacity(index))
            PaintingMaskOperations(
                visible = visible,
                canModify = unlocked,
                canEdit = editable,
                canApply = enabled && doc.canApplyMask(index, state.animation.timeline),
                canRemove = editable,
                canRename = enabled,
                rename = rename,
                toggle = { edit(LayerEdit.Node(index, NodeAction.EnableMask, if (visible) 0 else 1)) },
                invert = { edit(LayerEdit.Node(index, NodeAction.InvertMask)) },
                apply = { edit(LayerEdit.Node(index, NodeAction.ApplyMask)); back() },
                clear = { edit(LayerEdit.Node(index, NodeAction.ClearMask)) },
                remove = { edit(LayerEdit.Node(index, NodeAction.RemoveMask)); back() },
                selection = selection,
            )
            PaintingLayerToggle(
                painterResource(Res.drawable.ic_lock), stringResource(Res.string.layer_op_lock_layer),
                layer.node.maskLocked, enabled,
            ) { edit(layer.toggleTargetLock(index)) }
            return@Column
        }
        val canEditText = enabled && layer.node.hasText && !layer.alphaLocked && doc.canEdit(index)
        fun editText(id: String) {
            state.typography.editItem(index, id)
            back()
        }
        if (layer.node.hasText) {
            PaintingTextLayerItems(
                items = layer.node.textItems,
                enabled = canEditText,
                edit = ::editText,
                remove = { state.typography.removeItem(index, it) },
                add = {
                    state.typography.addItem(index)
                    back()
                },
            )
        }
        if (layer.node.stroke != null) StudioLayerStroke(state, layer, index, edit, rasterize)
        if (!layer.isBackground && layer.node.fill) StudioLayerPattern(state, layer, index, edit)
        StudioLayerColor(state, layer, index, edit)
        if (layer.isBackground) return@Column
        PaintingLayerBlendRow(
            stringResource(Res.string.style_blend), stringResource(layer.blend.title), enabled, blend,
        )
        if (layer.supportsPixelActions) {
            val available = state.available(Command.Filters) &&
                (index == doc.active || state.filterTargets().singleOrNull() == index)
            PaintingLayerFiltersRow(available, enabled = available) { execute(Command.Filters) }
        }
        PaintingLayerDivider()
        LayerOpacityDetails(state, layer, index, edit, enabled)
        PaintingLayerLabels(layer.colorLabel, enabled) { label ->
            if (label != layer.colorLabel) edit(LayerEdit.ColorLabel(index, label))
        }
        PaintingLayerDivider()
        val filter = LocalLayerFilter.current
        if (layer.node.adjustment && filter != null) {
            PaintingAdjustFilterLayer(enabled = unlocked) {
                filter(LayerEdit.Node(index, NodeAction.SetAdjustment))
            }
        }
        val hierarchy: @Composable () -> Unit = {
            PaintingLayerHierarchy(
                layer.node.depth > 0, targets.isNotEmpty(), unlocked,
                moveOut = { edit(LayerEdit.Node(index, NodeAction.MoveOut)) },
                moveIn = { groupPicker = true },
            )
        }
        val maskAction: @Composable () -> Unit = {
            if (layer.supportsTransparencyMask) {
                PaintingMaskAction(layer.node.hasMask, unlocked && (layer.node.hasMask || state.hasLayerRoom)) {
                    if (!state.busy && state.document === doc) {
                        val action = if (layer.node.hasMask) NodeAction.SelectMask else NodeAction.AddMask
                        edit(LayerEdit.Node(index, action))
                        back()
                    }
                }
                if (layer.node.group && layer.node.hasMask) PaintingGroupMaskHint()
            }
        }
        val toggleLock = { edit(LayerEdit.Lock(index, !layer.locked)) }
        val canDelete = enabled && state.canRemoveLayer(index)
        if (layer.node.group) {
            PaintingGroupOperations(
                locked = layer.locked,
                canDuplicate = enabled && state.available(Command.Duplicate),
                canRename = enabled,
                canDelete = canDelete,
                canMerge = enabled && doc.canFlatten(index, state.animation.timeline),
                canLock = enabled,
                duplicate = { execute(Command.Duplicate); back() },
                rename = rename,
                delete = remove,
                merge = { edit(LayerEdit.Node(index, NodeAction.FlattenGroup)); back() },
                toggleLock = toggleLock,
                mask = maskAction,
                extra = {
                    hierarchy()
                    selection()
                },
            )
        } else {
            if (layer.supportsPaint && !layer.node.hasText) {
                PaintingReferenceLayerToggle(layer.isReference, enabled) {
                    edit(LayerEdit.Reference(index, !layer.isReference))
                }
            }
            PaintingLayerCopyAndRename(
                canDuplicate = enabled && state.canDuplicateLayer(index),
                canRename = enabled,
                duplicate = {
                    if (index == doc.active) execute(Command.Duplicate) else action(Command.Duplicate)
                },
                rename = rename,
            )
            maskAction()
            // Vector edits are bound to the active line drawing. A filter detail can address a child row.
            val showActions = layer.supportsPixelActions || (layer.targetsVector && index == doc.active)
            PaintingLayerOperations(
                locked = layer.locked,
                alphaLocked = layer.alphaLocked,
                canClear = enabled && target.canClearTarget,
                canDelete = canDelete,
                canFlip = enabled && target.canFlipTarget,
                canMerge = enabled && target.canMergeDown(state.animation.timeline),
                canLock = enabled,
                canLockAlpha = unlocked && layer.supportsHostPixelActions,
                clear = { action(Command.Clear) },
                delete = remove,
                flipHorizontal = { action(Command.FlipLayerH) },
                flipVertical = { action(Command.FlipLayerV) },
                merge = { action(Command.MergeDown) },
                toggleLock = toggleLock,
                toggleAlpha = { edit(LayerEdit.AlphaLock(index, !layer.alphaLocked)) },
                showAlpha = layer.supportsHostPixelActions,
                showPixelActions = showActions,
                deleteLabel = stringResource(state.deleteLabel(index, Res.string.layer_op_delete_layer)),
                hierarchy = hierarchy,
                selection = selection,
            )
        }
        PaintingLayerAlphaToggles(
            layer.node.alpha == LayerAlpha.Clip, layer.node.alpha == LayerAlpha.Inherit,
            enabled = enabled && doc.canToggleAlpha(index, LayerAlpha.Inherit),
            canClip = enabled && doc.canToggleAlpha(index, LayerAlpha.Clip),
            toggleClip = { edit(doc.toggleAlpha(index, LayerAlpha.Clip)) },
            toggleInherit = { edit(doc.toggleAlpha(index, LayerAlpha.Inherit)) },
        )
        if (layer.node.group) {
            PaintingGroupPassThrough(layer.node.passThrough, unlocked, maskEnabled = layer.node.maskEnabled == true) {
                if (!state.busy && state.document === doc) {
                    edit(LayerEdit.Node(index, NodeAction.SetPassThrough, if (layer.node.passThrough) 0 else 1))
                }
            }
        }
        layer.node.textItems.firstOrNull()?.let { item ->
            PaintingLayerAction(
                painterResource(Res.drawable.ic_text), stringResource(Res.string.typography_edit_text), canEditText,
            ) { editText(item.id) }
        }
        if (layer.node.rasterizable && layer.node.stroke == null) {
            PaintingLayerAction(
                painterResource(Res.drawable.ic_rasterize), stringResource(layer.rasterizeLabel),
                enabled && doc.canRasterize(index, state.animation.timeline), rasterize,
            )
        }
        PaintingLayerToggle(
            painterResource(Res.drawable.ic_eye), stringResource(Res.string.layer_visible), layer.visible, enabled,
        ) { edit(LayerEdit.Show(index, !layer.visible)) }
    }
}
