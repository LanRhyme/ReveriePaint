// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** Use document indices for edits even though layers are displayed topmost first. */
@Composable
fun StudioQuickLayers(state: StudioState, onCommand: (Command) -> Unit, onLayerEdit: (LayerEdit) -> Unit) {
    val document = state.document
    val current = document.current
    var details by remember(current?.id) { mutableStateOf(false) }
    if (details || !document.independentFrames) {
        StudioLayerPanel(state, onCommand, onLayerEdit, closeQuickDetails = if (details) ({ details = false }) else null)
        return
    }
    val solo = state.flipbook.display.solo
    val retained = remember(document.layers, solo) { solo?.let(document::soloRows) }
    val list = rememberLazyListState()
    val colors = RevoTheme.colors
    LaunchedEffect(document.active, document.layers.size) {
        if (current != null) {
            val at = document.layers.lastIndex - document.active
            if (list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.requestScrollToItem(at)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showPreview = maxWidth >= 190.dp
        val showOpacity = maxWidth >= 250.dp
        Column(Modifier.fillMaxSize().padding(4.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                val index = document.active
                val unlocked = !state.busy && current != null && document.unlocked(index)
                val groupName = document.defaultGroupName()
                PaintingQuickLayerTools(
                    addLabel = stringResource(Command.AddLayer.title),
                    moreLabel = stringResource(Res.string.layer_more_types),
                    clipped = current?.node?.let { !it.maskSelected && it.alpha == LayerAlpha.Clip } == true,
                    inherited = current?.node?.let { !it.maskSelected && it.alpha == LayerAlpha.Inherit } == true,
                    canClip = !state.busy && document.canToggleAlpha(index, LayerAlpha.Clip),
                    canInherit = !state.busy && document.canToggleAlpha(index, LayerAlpha.Inherit),
                    canAdd = state.available(Command.AddLayer),
                    canGroup = !state.busy && document.canGroup(index, emptySet(), above = false),
                    add = { onCommand(Command.AddLayer) },
                    group = { onLayerEdit(LayerEdit.Branches(index, emptyList(), NodeAction.Group, name = groupName)) },
                    toggleClip = { onLayerEdit(document.toggleAlpha(index, LayerAlpha.Clip)) },
                    toggleInherit = { onLayerEdit(document.toggleAlpha(index, LayerAlpha.Inherit)) },
                    details = if (current == null) null else ({ details = true }),
                )
                ActionIcon(
                    Icons.Rounded.LibraryAdd, stringResource(Command.Duplicate.title),
                    enabled = current != null && state.available(Command.Duplicate),
                ) { onCommand(Command.Duplicate) }
                if (current != null) {
                    ActionIcon(
                        Icons.Rounded.GridOn,
                        stringResource(if (current.alphaLocked) Res.string.alpha_locked else Res.string.alpha_lock),
                        enabled = unlocked && current.supportsHostPixelActions, selected = current.alphaLocked,
                    ) { onLayerEdit(LayerEdit.AlphaLock(document.active, !current.alphaLocked)) }
                }
                QuickEditor(state, DockItem.LAYERS, Icons.Rounded.Layers,
                    stringResource(Res.string.quick_open_layers)) {
                    StudioLayers(state, onCommand, onLayerEdit)
                }
            }
            if (document.layers.isEmpty()) {
                Text(stringResource(Res.string.quick_no_layers), color = colors.subText, fontSize = 12.sp)
            }
            LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(document.layers.size, key = { document.layers[document.layers.lastIndex - it].id }) { reverse ->
                    val i = document.layers.lastIndex - reverse
                    val layer = document.layers[i]
                    val selected = i == document.active
                    val labeled = layer.colorLabel in 1..8
                    val tint = if (labeled) {
                        Modifier.background(layerRowBackground(layer.colorLabel, colors.accent, selected))
                    } else Modifier
                    val alpha = if (retained != null && i !in retained) .35f else 1f
                    val row = Modifier.fillMaxWidth().alpha(alpha).then(tint)
                    Row(row, verticalAlignment = Alignment.CenterVertically) {
                        ActionIcon(
                            if (layer.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                            stringResource(if (layer.visible) Res.string.layer_hidden else Res.string.layer_visible),
                            enabled = !state.busy,
                        ) { onLayerEdit(LayerEdit.Show(i, !layer.visible)) }
                        RevoTextButton(
                            { onLayerEdit(LayerEdit.Select(i)) }, Modifier.weight(1f),
                            primary = selected && !labeled, enabled = !state.busy,
                        ) {
                            if (showPreview && layer.preview != null) {
                                Image(
                                    layer.preview, null,
                                    Modifier.size(22.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                                        .background(colors.hairline),
                                )
                            }
                            Text(
                                layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (i + 1) },
                                modifier = Modifier.weight(1f, fill = false), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                            )
                            if (showOpacity) Text("${layer.targetOpacity.opacityPercent()}%", fontSize = 11.sp)
                        }
                        ActionIcon(
                            if (layer.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            stringResource(if (layer.locked) Res.string.layer_unlock else Res.string.layer_locked),
                            enabled = !state.busy && !layer.isBackground,
                        ) { onLayerEdit(LayerEdit.Lock(i, !layer.locked)) }
                    }
                }
            }
        }
    }
}
