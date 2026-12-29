// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.key.*
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.DragButton
import com.reverie.paint.model.DragKey
import com.reverie.paint.model.ShortcutDragState
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.PaletteAnchor

private fun Key.button() = when (this) {
    Key.CtrlLeft -> DragButton.CTRL_LEFT
    Key.CtrlRight -> DragButton.CTRL_RIGHT
    Key.MetaLeft -> DragButton.META_LEFT
    Key.MetaRight -> DragButton.META_RIGHT
    Key.AltLeft -> DragButton.ALT_LEFT
    Key.AltRight -> DragButton.ALT_RIGHT
    Key.Spacebar -> DragButton.SPACE
    Key.R -> DragButton.R
    Key.Q -> DragButton.Q
    else -> null
}

internal val StudioTool.dragScope: String
    get() = when (this) {
        StudioTool.Brush -> "brush"
        StudioTool.Eraser -> "eraser"
        else -> "global"
    }

internal class StudioDragInput(private val state: StudioState) {
    private val keys = ShortcutDragState()
    var action by mutableStateOf(DragAction.OFF)
        private set
    var pointer = Offset.Unspecified
    private var editingPalette = false

    // The numeric editor is hosted by the transient palette. Keep it alive while the user types.
    fun editPalette(active: Boolean) {
        editingPalette = active
        if (!active && action != DragAction.PALETTE) state.windows = state.windows.dismissTemporaryColor()
    }
    val canDismiss get() = action != DragAction.OFF &&
        (!keys.inContact || action == DragAction.ROTATE || action == DragAction.PAN)

    private fun resolve(key: DragKey): DragAction? {
        if (state.shortcuts.owner(key.key) != null) return null
        return key.resolve(state.shortcutDrags, state.tool.dragScope)
    }

    // Some hosts deliver Alt only in the pointer modifiers when focus enters the canvas.
    fun onPress(alt: Boolean, ctrl: Boolean, shift: Boolean): DragAction {
        if (!alt || shift || action != DragAction.OFF) return action
        return resolve(if (ctrl) DragKey.SIZE else DragKey.ALT) ?: DragAction.OFF
    }

    fun press(event: KeyEvent): Boolean {
        val button = event.key.button() ?: return false
        val handled = keys.press(
            button, ctrl = event.isCtrlPressed || event.isMetaPressed,
            alt = event.isAltPressed, shift = event.isShiftPressed, resolve = ::resolve,
        )
        sync()
        return handled
    }

    fun release(event: KeyEvent): Boolean {
        val button = event.key.button() ?: return false
        val handled = keys.release(button, event.isAltPressed, ::resolve)
        sync()
        return handled
    }

    fun contact(active: Boolean) {
        keys.inContact = active
        sync()
    }

    fun reset() {
        keys.reset()
        pointer = Offset.Unspecified
        sync()
    }

    private fun sync() {
        if (keys.action == action) return
        if (action == DragAction.PALETTE && !editingPalette) {
            state.windows = state.windows.dismissTemporaryColor()
        }
        action = keys.action
        if (action == DragAction.PALETTE && !state.panelVisible(DockItem.QUICK_COLOR)) {
            val follow = state.quickColorFollowsStylus || (!state.studio && !state.quickColorPlacement.hasAnchor)
            val point = pointer.takeIf { it.isSpecified && follow }
            val anchor = PaletteAnchor(point?.x, point?.y)
            state.windows = if (state.studio) state.windows.toggleTemporaryColor(anchor)
            else state.windows.copy(temporaryColor = anchor)
        }
    }
}

internal val DragAction.canvasTool: StudioTool?
    get() = when (this) {
        DragAction.PAN, DragAction.ROTATE -> StudioTool.Hand
        DragAction.ERASE -> StudioTool.Eraser
        DragAction.PICK -> StudioTool.Picker
        DragAction.ZOOM -> StudioTool.Zoom
        else -> null
    }
