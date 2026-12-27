// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private enum class LayerPage { List, Details, Blend }

private val desktopModes = LayerMode.entries.associateBy { if (it == LayerMode.Difference) "difference" else it.id }

@Composable
fun StudioLayers(state: StudioState, execute: (Command) -> Unit, onEdit: (LayerEdit) -> Unit) {
    val doc = state.document
    val active = doc.active
    val current = doc.current ?: return
    val list = rememberLazyListState()
    var collapsed by remember { mutableStateOf(emptySet<Long>()) }
    val rows = remember(doc.layers, collapsed) { doc.visibleRows(collapsed) }
    val groupName = stringResource(Res.string.layer_default_group)
    var page by remember(current.id) { mutableStateOf(LayerPage.List) }
    var blendLayerId by remember(current.id) { mutableStateOf<Long?>(null) }
    var rename by remember(current.id) { mutableStateOf(false) }
    var remove by remember(current.id) { mutableStateOf(false) }
    val deleteTitle = stringResource(Res.string.delete_layer)
    val renameTitle = stringResource(Res.string.rename_layer)
    if (rename) {
        NameDialog(state, renameTitle, current.name, { rename = false }, { it.isNotBlank() && it.length <= 1024 }) {
            onEdit(LayerEdit.Rename(active, it))
            rename = false
        }
    }
    if (remove) {
        RevoConfirmDialog(
            deleteTitle, current.name, deleteTitle, stringResource(Res.string.cancel),
            onConfirm = {
                remove = false
                onEdit(LayerEdit.Remove(active))
            }, onDismissRequest = { remove = false }, isDestructive = true,
        )
    }

    val blendIndex = blendLayerId?.let { id -> doc.layers.indexOfFirst { it.id == id } } ?: active
    if (page == LayerPage.Blend && blendIndex in doc.layers.indices) {
        val layer = doc.layers[blendIndex]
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
    if (page == LayerPage.Details) {
        StudioLayerDetails(
            state, current, active, onEdit, execute, { page = LayerPage.List },
            { blendLayerId = null; page = LayerPage.Blend }, { rename = true }, { remove = true },
        )
        return
    }
    LaunchedEffect(current.id, current.node.depth) {
        val parents = doc.ancestors(active).map { doc.layers[it].id }.toSet()
        val expanded = collapsed - parents
        val at = doc.visibleRows(expanded).indexOfFirst { it.index == active }
        collapsed = expanded
        if (at >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.requestScrollToItem(at)
    }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Box(Modifier.width(this@BoxWithConstraints.maxWidth.coerceAtLeast(296.dp))) {
                    PaintingLayerActions(
                        divider = RevoTheme.colors.hairline,
                        create = {
                            ActionIcon(
                                vectorResource(Res.drawable.ic_square_plus), stringResource(Res.string.add_layer),
                                !state.busy,
                            ) {
                                execute(Command.AddLayer)
                            }
                            ActionIcon(
                                vectorResource(Res.drawable.ic_folder), stringResource(Res.string.layer_add_group),
                                !state.busy && doc.canGroup(active),
                            ) { onEdit(LayerEdit.Node(active, NodeAction.Group, name = groupName)) }
                            ActionIcon(
                                vectorResource(Res.drawable.ic_copy), stringResource(Command.Duplicate.title),
                                state.available(Command.Duplicate),
                            ) { execute(Command.Duplicate) }
                            LayerOptions(state, active, { rename = true }, onEdit)
                        },
                        properties = {
                            ActionIcon(
                                vectorResource(Res.drawable.ic_merge_down), stringResource(Command.MergeDown.title),
                                state.available(Command.MergeDown),
                            ) { execute(Command.MergeDown) }
                            ActionIcon(
                                vectorResource(Res.drawable.ic_alpha_lock),
                                stringResource(
                                    if (current.alphaLocked) Res.string.alpha_locked else Res.string.alpha_lock,
                                ),
                                !state.busy && current.node.paint, selected = current.alphaLocked,
                            ) { onEdit(LayerEdit.AlphaLock(active, !current.alphaLocked)) }
                            ActionIcon(
                                vectorResource(Res.drawable.ic_trash), deleteTitle,
                                !state.busy && doc.canDelete(active),
                            ) { remove = true }
                            ActionIcon(
                                vectorResource(if (current.locked) Res.drawable.ic_lock else Res.drawable.ic_lock_open),
                                stringResource(
                                    if (current.locked) Res.string.layer_unlock else Res.string.layer_locked,
                                ),
                                !state.busy, selected = current.locked,
                            ) { onEdit(LayerEdit.Lock(active, !current.locked)) }
                        },
                    )
                }
            }
        }
        LazyColumn(Modifier.weight(1f), state = list) {
            items(rows.size, key = { doc.layers[rows[it].index].id }) { reverse ->
                val row = rows[reverse]
                val index = row.index
                val id = doc.layers[index].id
                StudioLayerRow(
                    doc.layers[index], index, index == active, !state.busy, onEdit,
                    row, id in collapsed, onCollapse = {
                        collapsed = if (id in collapsed) collapsed - id else collapsed + id
                    },
                    onDetails = { page = LayerPage.Details },
                    onBlend = {
                        blendLayerId = doc.layers[index].id
                        page = LayerPage.Blend
                    },
                )
            }
        }
    }
}

@Composable
private fun LayerOptions(state: StudioState, index: Int, rename: () -> Unit, edit: (LayerEdit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ActionIcon(
            vectorResource(Res.drawable.ic_layers), stringResource(Res.string.style_layer_options), !state.busy,
        ) { open = true }
        RevoDropdownMenu(open, { open = false }) {
            RevoDropdownMenuItem(stringResource(Res.string.rename_layer), onClick = { open = false; rename() })
            val doc = state.document
            val layer = doc.layers[index]
            val name = stringResource(Res.string.layer_default_fill)
            val clone = stringResource(Res.string.layer_clone)
            val ink = state.color.toArgb()
            val unlocked = doc.unlocked(index)
            fun apply(change: LayerEdit) {
                open = false
                edit(change)
            }
            val up = doc.sibling(index, true)
            val down = doc.sibling(index, false)
            RevoDropdownMenuItem(
                stringResource(Res.string.layer_up), enabled = unlocked && up != null,
                onClick = { up?.let { apply(LayerEdit.Move(index, it)) } },
            )
            RevoDropdownMenuItem(
                stringResource(Res.string.layer_down), enabled = unlocked && down != null,
                onClick = { down?.let { apply(LayerEdit.Move(index, it)) } },
            )
            if (layer.node.group) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.layer_ungroup), enabled = unlocked && doc.layers.size > 1,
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
            RevoDropdownMenuItem(
                name, enabled = if (layer.node.group) unlocked else doc.unlocked(doc.parent(index)),
                onClick = { apply(LayerEdit.Node(index, NodeAction.AddFill, ink, name)) },
            )
            if (layer.node.paint) {
                RevoDropdownMenuItem(
                    clone, enabled = doc.unlocked(doc.parent(index)),
                    onClick = { apply(LayerEdit.Node(index, NodeAction.Clone, name = clone)) },
                )
            }
            if (layer.node.kind == LayerKind.Fill) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.layer_set_fill_ink), enabled = unlocked,
                    onClick = { apply(LayerEdit.Node(index, NodeAction.SetFill, ink)) },
                )
            }
            if (!layer.node.group && !layer.node.paint) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.layer_op_rasterize), enabled = unlocked,
                    onClick = { apply(LayerEdit.Node(index, NodeAction.Rasterize)) },
                )
            }
        }
    }
}

@Composable
private fun StudioLayerRow(
    layer: StudioLayer, index: Int, selected: Boolean, enabled: Boolean, edit: (LayerEdit) -> Unit,
    row: LayerTreeRow, collapsed: Boolean, onCollapse: () -> Unit,
    onDetails: () -> Unit, onBlend: () -> Unit,
) {
    val colors = RevoTheme.colors
    Box(Modifier.fillMaxWidth().height(52.dp).clickable(enabled = enabled) {
        if (selected) onDetails() else edit(LayerEdit.Select(index))
    }) {
        LayerSelection(if (selected) colors.accent.copy(.16f) else Color.Transparent, colors.accent, selected)
        PaintingLayerRow(Modifier.fillMaxSize().padding(end = 6.dp)) {
            ActionIcon(
                vectorResource(if (layer.visible) Res.drawable.ic_eye else Res.drawable.ic_eye_off),
                stringResource(if (layer.visible) Res.string.layer_hidden else Res.string.layer_visible), enabled,
            ) { edit(LayerEdit.Show(index, !layer.visible)) }
            PaintingLayerGuides(layer.node.depth, row.hasNextSibling, row.openDepths)
            PaintingLayerThumbnail(colors.hairline) {
                if (layer.node.group) PaintingGroupThumbnail()
                else layer.preview?.let { Image(it, null, Modifier.fillMaxSize()) }
            }
            if (layer.node.group) PaintingGroupChevron(collapsed, onCollapse)
            PaintingLayerCaption(
                layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (index + 1) },
                selected, Modifier.weight(1f),
            ) {
                LayerOpacity(layer, index, edit)
                if (!layer.node.paint && !layer.node.group) {
                    val label = if (layer.node.kind == LayerKind.Fill) Res.string.layer_type_fill
                    else Res.string.layer_clone
                    Text(stringResource(label), fontSize = 10.sp, color = colors.subText, maxLines = 1)
                }
                if (layer.blend != LayerMode.Normal) {
                    LayerAttributeChip(
                        stringResource(layer.blend.title), stringResource(Res.string.style_blend),
                        modified = true, onClick = onBlend, modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
            if (layer.alphaLocked) Icon(
                vectorResource(Res.drawable.ic_alpha_lock), stringResource(Res.string.alpha_locked),
                Modifier.size(14.dp), colors.accent,
            )
            if (layer.locked) ActionIcon(
                vectorResource(Res.drawable.ic_lock), stringResource(Res.string.layer_unlock), enabled,
            ) {
                edit(LayerEdit.Lock(index, false))
            }
        }
    }
}

@Composable
private fun LayerOpacity(layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.style_layer_opacity)
    Box {
        val currentEdit by rememberUpdatedState(edit)
        val scrub = remember(index, layer.id) {
            LayerOpacityScrub(
                onChange = {},
                onEnd = { start, end ->
                    if (end != start) currentEdit(LayerEdit.Opacity(index, (end * 255f / 100).roundToInt()))
                },
            )
        }
        LayerOpacityChip(
            (layer.opacity * 100f / 255).roundToInt(), title,
            Modifier.clickable { open = true }, scrub = scrub, livePreview = false,
        )
        RevoDropdownMenu(open, { open = false }, minWidth = 214.dp) {
            var opacity by remember(layer.opacity) { mutableIntStateOf(layer.opacity) }
            RevoQuickSlider(
                opacity / 255f, { opacity = (it * 255).roundToInt() },
                title, "${(opacity * 100f / 255).roundToInt()}%",
                modifier = Modifier.padding(10.dp).width(190.dp).height(28.dp),
                onValueChangeFinished = {
                    if (opacity != layer.opacity) edit(LayerEdit.Opacity(index, opacity))
                },
            )
        }
    }
}

@Composable
private fun StudioLayerDetails(
    state: StudioState, layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit,
    execute: (Command) -> Unit, back: () -> Unit, blend: () -> Unit, rename: () -> Unit, remove: () -> Unit,
) {
    val enabled = !state.busy
    var opacity by remember(layer.id, layer.opacity) { mutableIntStateOf(layer.opacity) }
    var input by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.style_layer_opacity)
    val percent = (opacity * 100f / 255f).roundToInt()
    fun apply(value: Int) {
        if (enabled && value != layer.opacity) edit(LayerEdit.Opacity(index, value))
    }
    if (input) {
        NameDialog(
            state, "$title (0–100%)", percent.toString(), { input = false },
            { it.toIntOrNull()?.let { v -> v in 0..100 } == true },
        ) {
            apply((it.toInt() * 255f / 100).roundToInt())
            input = false
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PaintingLayerHeading(stringResource(Res.string.layer_settings_title), stringResource(Res.string.common_back), back)
        PaintingLayerBlendRow(
            stringResource(Res.string.style_blend), stringResource(layer.blend.title), enabled, blend,
        )
        PaintingLayerOpacity(
            title, opacity / 255f, { opacity = (it * 255).roundToInt() },
            { apply(opacity); opacity = layer.opacity }, enabled,
        ) {
            RevoTextButton({ input = true }, enabled = enabled, modifier = Modifier.height(28.dp)) {
                Text("$percent%", fontSize = 13.sp)
            }
        }
        PaintingLayerToggle(
            painterResource(Res.drawable.ic_eye), stringResource(Res.string.layer_visible), layer.visible, enabled,
        ) { edit(LayerEdit.Show(index, !layer.visible)) }
        StudioInnerDivider()
        PaintingLayerAction(
            painterResource(Res.drawable.ic_rename), stringResource(Res.string.rename_layer), enabled, rename,
        )
        PaintingLayerOperations(
            locked = layer.locked,
            alphaLocked = layer.alphaLocked,
            canClear = state.available(Command.Clear),
            canDelete = enabled && state.document.canDelete(index),
            canFlip = state.available(Command.FlipLayerH),
            canMerge = state.available(Command.MergeDown),
            canLock = enabled,
            canLockAlpha = enabled && layer.node.paint,
            clear = { execute(Command.Clear) },
            delete = remove,
            flipHorizontal = { execute(Command.FlipLayerH) },
            flipVertical = { execute(Command.FlipLayerV) },
            merge = { execute(Command.MergeDown) },
            toggleLock = { edit(LayerEdit.Lock(index, !layer.locked)) },
            toggleAlpha = { edit(LayerEdit.AlphaLock(index, !layer.alphaLocked)) },
        )
    }
}
