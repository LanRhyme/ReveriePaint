// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.studio.resources.*

/** Canvas-local input, window-relative popup and document-space samples have different origins. */
class StudioLayerHit {
    internal var origin = Offset.Zero
    private var generation = 0L
    internal var waiting = false
        private set
    var anchor: Offset? by mutableStateOf(null)
        private set
    var indices: List<Int> by mutableStateOf(emptyList())
        private set
    var visible by mutableStateOf(false)
        private set

    fun begin(): Long {
        dismiss()
        return generation
    }

    fun complete(ticket: Long, anchor: Offset, indices: List<Int>): Boolean {
        if (ticket != generation) return false
        generation++
        this.anchor = anchor
        this.indices = indices
        visible = indices.isNotEmpty()
        return true
    }

    internal fun show(anchor: Offset, indices: List<Int>) = complete(begin(), anchor, indices)

    internal fun arm() {
        dismiss()
        waiting = true
    }

    internal fun cancelRequest() {
        generation++
        waiting = false
    }

    fun dismiss() {
        cancelRequest()
        // Keep the contents alive while the popup animates out.
        visible = false
    }
}

internal fun StudioState.pickAtCanvasPoint(input: CanvasInput, point: Offset) {
    if (!point.isFinite || !available(Command.PickLayer)) return
    val doc = FloatArray(2)
    viewport.screenToDoc(point.x, point.y, doc)
    input.selectLayerAtPoint(layerHit.origin + point, doc[0], doc[1])
}

fun StudioState.pickLayerFromShortcut(input: CanvasInput) {
    if (!available(Command.PickLayer) || keyboard.contact || layerHit.visible) return
    val point = keyboard.drag.pointer
    if (keyboard.hasCanvasPoint() && point.isFinite) {
        pickAtCanvasPoint(input, point)
    } else {
        layerHit.arm()
        actions.show(Res.string.shortcut_pick_hint, Res.drawable.ic_layers)
    }
}
