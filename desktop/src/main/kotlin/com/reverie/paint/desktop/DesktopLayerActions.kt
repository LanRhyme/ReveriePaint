// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.Command
import com.reverie.paint.studio.FrameMode
import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.LayerRowAction
import com.reverie.paint.studio.canSolo
import com.reverie.paint.studio.swipeClears

/** Selection and command execution share the document worker. Never run a command on a stale row. */
internal fun DesktopSession.runLayerRowAction(id: Long, action: LayerRowAction) {
    if (state.busy || drawing || error != null) return
    val doc = state.document
    val index = doc.layers.indexOfFirst { it.id == id }
    if (index < 0) return
    val view = state.flipbook.display
    val wasCurrent = index == doc.active
    if (action == LayerRowAction.Solo && !doc.canSolo(index, view)) return
    if (action == LayerRowAction.Clear && !doc.swipeClears(index)) return
    if (!wasCurrent) layer(LayerEdit.Select(index))
    settled {
        val current = state.document
        if (current.current?.id != id || current.layers != doc.layers) return@settled
        when (action) {
            LayerRowAction.Duplicate -> if (state.available(Command.Duplicate)) command(Command.Duplicate)
            LayerRowAction.Clear -> if (current.swipeClears(index) && state.available(Command.Clear)) {
                command(Command.Clear)
            }
            LayerRowAction.Solo -> if (state.flipbook.display == view && current.canSolo(index, view)) {
                val mode = if (wasCurrent && view.mode == FrameMode.CURRENT) FrameMode.ALL else FrameMode.CURRENT
                if (mode != view.mode) showFrames(view.copy(mode = mode))
            }
        }
    }
}
