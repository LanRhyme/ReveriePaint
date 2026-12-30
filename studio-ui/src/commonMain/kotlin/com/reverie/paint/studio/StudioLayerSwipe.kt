// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.NodeAction
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

/** A single revealed row, keyed by layer identity. Swipe state never changes the document. */
internal class LayerSwipe {
    var revealed by mutableStateOf<Long?>(null)
    var moving by mutableStateOf<Long?>(null)
    var offset by mutableFloatStateOf(0f)
}

fun StudioDocument.swipeClears(index: Int): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    if (!layer.supportsPixelActions && !layer.targetsVector) return false
    // Attached masks are part of their host. A locked paint layer still counts as a layer.
    return layers.count { !it.isBackground } == 1
}

fun StudioDocument.canClearFromDrawer(index: Int): Boolean {
    if (!swipeClears(index)) return false
    if (layers[index].targetsVector) return index == active && canClearTarget
    return canEdit(index) && !layers[index].alphaLocked
}

/** A hidden target and its parents are shown only in the projection. Mask inspection ignores its enabled flag. */
fun StudioDocument.canSolo(index: Int, display: FrameDisplay): Boolean {
    if (display.pin || display.mode == FrameMode.ONION) return false
    val layer = layers.getOrNull(index) ?: return false
    return if (layer.node.maskSelected) layer.node.hasMask else !layer.node.adjustment
}

@Composable
internal fun StudioLayerSwipeRow(
    state: StudioState,
    index: Int,
    swipe: LayerSwipe,
    batch: Set<Int>,
    edit: (LayerEdit) -> Unit,
    remove: () -> Unit,
    content: @Composable () -> Unit,
) {
    val doc = state.document
    val layer = doc.layers[index]
    val id = layer.id
    val moving = swipe.moving == id
    val revealed = swipe.revealed == id
    val width = with(LocalDensity.current) { layerDrawerWidth.roundToPx() }
    val offset by animateFloatAsState(
        targetValue = when {
            moving -> swipe.offset
            revealed -> -width.toFloat()
            else -> 0f
        },
        animationSpec = if (moving) snap() else RevoTheme.motion.springSpec(
            dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium,
        ),
        label = "layerSwipe",
    )
    Box(Modifier.fillMaxWidth().height(state.appearance.layerHeight.dp).clipToBounds()) {
        Box(Modifier.fillMaxSize().offset { IntOffset(offset.roundToInt(), 0) }) {
            content()
            if (revealed) {
                Box(Modifier.matchParentSize().clickable { swipe.revealed = null })
            }
        }
        if (revealed || offset < 0f) {
            val action = LocalLayerRowAction.current
            val enabled = !state.busy && revealed && !moving
            fun run(command: LayerRowAction) {
                swipe.revealed = null
                action?.invoke(id, command)
            }
            val placement = Modifier.align(Alignment.CenterEnd).offset { IntOffset(width + offset.roundToInt(), 0) }
            // Multi-selection includes the mask owner. Its drawer still targets only the selected mask.
            if (layer.node.maskSelected) {
                fun mask(operation: NodeAction) {
                    swipe.revealed = null
                    edit(LayerEdit.Node(index, operation))
                }
                val unlocked = enabled && doc.canModifySelectedMask(index)
                PaintingLayerDrawer(
                    modifier = placement,
                    mask = true,
                    copyEnabled = unlocked,
                    soloEnabled = enabled && doc.canApplyMask(index, state.animation.timeline),
                    removeEnabled = unlocked,
                    copyOrInvert = { mask(NodeAction.InvertMask) },
                    soloOrApply = { mask(NodeAction.ApplyMask) },
                    remove = { mask(NodeAction.RemoveMask) },
                )
                return@Box
            }
            val multiple = index in batch && (batch.size > 1 || state.animation.timeline != null)
            // Animation removal already isolates the current cel, even on the only paint layer.
            val clear = !multiple && state.animation.timeline == null && doc.swipeClears(index)
            PaintingLayerDrawer(
                modifier = placement,
                clear = clear,
                copyEnabled = enabled && action != null && doc.unlocked(doc.parent(index)),
                soloEnabled = enabled && action != null && doc.canSolo(index, state.flipbook.display),
                removeEnabled = enabled && when {
                    multiple -> state.canDeleteBranches(batch)
                    clear -> action != null && doc.canClearFromDrawer(index)
                    else -> state.canRemoveLayer(index)
                },
                copyOrInvert = { run(LayerRowAction.Duplicate) },
                soloOrApply = { run(LayerRowAction.Solo) },
                remove = {
                    swipe.revealed = null
                    if (clear) run(LayerRowAction.Clear) else remove()
                },
            )
        }
    }
}
