// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.Command
import com.reverie.paint.studio.FrameMode
import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.LayerRowAction
import com.reverie.paint.studio.canClearFromDrawer
import com.reverie.paint.studio.canSolo

/** Selection and command execution share the document worker. Never run a command on a stale row. */
internal fun DesktopSession.runLayerRowAction(id: Long, action: LayerRowAction) {
    if (state.busy || drawing || error != null) return
    if (state.typography.active) {
        state.typography.finish(true) { runLayerRowAction(id, action) }
        return
    }
    val doc = state.document
    val index = doc.layers.indexOfFirst { it.id == id }
    if (index < 0) return
    val view = state.flipbook.display
    val wasCurrent = index == doc.active
    if (action == LayerRowAction.Solo && !doc.canSolo(index, view)) return
    if (action == LayerRowAction.Clear) {
        // Clear the touched plane without selecting it or clipping the operation to the canvas selection.
        if (doc.canClearFromDrawer(index)) layer(LayerEdit.Action(index, id, Command.Clear))
        return
    }
    // Selecting a different row returns the previous mask to its paint target. Keep
    // the stale-row guard strict for all other properties, order and thumbnails.
    val previous = doc.current
    val expected = if (!wasCurrent && previous?.node?.maskSelected == true) {
        doc.layers.toMutableList().apply {
            this[doc.active] = previous.copy(node = previous.node.copy(maskSelected = false))
        }
    } else doc.layers
    if (!wasCurrent) layer(LayerEdit.Select(index))
    settled {
        val current = state.document
        if (current.current?.id != id || current.layers != expected) return@settled
        when {
            action == LayerRowAction.Duplicate && state.available(Command.Duplicate) -> command(Command.Duplicate)
            action == LayerRowAction.Solo && state.flipbook.display == view && current.canSolo(index, view) -> {
                val mode = if (wasCurrent && view.mode == FrameMode.CURRENT) FrameMode.ALL else FrameMode.CURRENT
                if (mode != view.mode) showFrames(view.copy(mode = mode))
            }
        }
    }
}
