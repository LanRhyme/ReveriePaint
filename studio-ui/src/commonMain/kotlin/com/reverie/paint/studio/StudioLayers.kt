// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
fun StudioLayers(state: StudioState, execute: (Command) -> Unit, onEdit: (LayerEdit) -> Unit) {
    val doc = state.document
    val active = doc.active
    val current = doc.current ?: return
    val list = rememberLazyListState()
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

    LaunchedEffect(active, doc.layers.size) {
        val at = doc.layers.lastIndex - active
        if (list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.requestScrollToItem(at)
    }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Box(Modifier.width(this@BoxWithConstraints.maxWidth.coerceAtLeast(264.dp))) {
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
                                !state.busy, selected = current.alphaLocked,
                            ) { onEdit(LayerEdit.AlphaLock(active, !current.alphaLocked)) }
                            ActionIcon(
                                vectorResource(Res.drawable.ic_trash), deleteTitle,
                                !state.busy && doc.layers.size > 1 && !current.locked,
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
            items(doc.layers.size, key = { doc.layers[doc.layers.lastIndex - it].id }) { reverse ->
                val index = doc.layers.lastIndex - reverse
                StudioLayerRow(doc.layers[index], index, index == active, !state.busy, onEdit)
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
            RevoDropdownMenuItem(
                stringResource(Res.string.layer_up), enabled = index < state.document.layers.lastIndex,
                onClick = { open = false; edit(LayerEdit.Move(index, index + 1)) },
            )
            RevoDropdownMenuItem(
                stringResource(Res.string.layer_down), enabled = index > 0,
                onClick = { open = false; edit(LayerEdit.Move(index, index - 1)) },
            )
        }
    }
}

@Composable
private fun StudioLayerRow(
    layer: StudioLayer, index: Int, selected: Boolean, enabled: Boolean, edit: (LayerEdit) -> Unit,
) {
    val colors = RevoTheme.colors
    Box(Modifier.fillMaxWidth().height(52.dp).clickable(enabled = enabled) { edit(LayerEdit.Select(index)) }) {
        LayerSelection(if (selected) colors.accent.copy(.16f) else Color.Transparent, colors.accent, selected)
        PaintingLayerRow(Modifier.fillMaxSize().padding(end = 6.dp)) {
            ActionIcon(
                vectorResource(if (layer.visible) Res.drawable.ic_eye else Res.drawable.ic_eye_off),
                stringResource(if (layer.visible) Res.string.layer_hidden else Res.string.layer_visible), enabled,
            ) { edit(LayerEdit.Show(index, !layer.visible)) }
            PaintingLayerThumbnail(colors.hairline) {
                layer.preview?.let { Image(it, null, Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (index + 1) },
                    color = if (layer.visible) colors.text else colors.subText,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LayerOpacity(layer, index, edit)
                    LayerBlend(layer, index, edit)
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
private fun LayerBlend(layer: StudioLayer, index: Int, edit: (LayerEdit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        LayerAttributeChip(
            stringResource(layer.blend.title), stringResource(Res.string.style_blend),
            layer.blend != LayerMode.Normal, { open = true },
        )
        RevoDropdownMenu(open, { open = false }) {
            LayerMode.entries.forEach { mode ->
                RevoDropdownMenuItem(
                    stringResource(mode.title), selected = mode == layer.blend,
                    onClick = { open = false; edit(LayerEdit.Blend(index, mode)) },
                )
            }
        }
    }
}
