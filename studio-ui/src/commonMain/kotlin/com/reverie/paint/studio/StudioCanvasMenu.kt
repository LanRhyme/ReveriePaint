// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.key.*
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.QuickAction
import com.reverie.paint.model.QuickMenuLayout
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

private const val SLIDE_THRESHOLD_DP = 48f

/** A desktop document has no Android plugin window. Preserve its slot across backup round trips. */
private val menuChoices = CanvasEditAction.available.filterNot {
    it is CanvasEditAction.Shortcut && it.action == QuickAction.PLUGIN_WINDOW
}

class StudioCanvasMenu {
    private var saved by mutableStateOf(CanvasEditAction.defaults)
    internal val actions by derivedStateOf { saved.filter { it in menuChoices }.ifEmpty { CanvasEditAction.defaults } }
    private var generation = 0L
    internal var visible by mutableStateOf(false)
        private set
    internal var sliding by mutableStateOf(false)
        private set
    internal var hoverIndex by mutableIntStateOf(-1)
        private set
    internal var customizing by mutableStateOf(false)
        private set
    internal var anchor by mutableStateOf<Offset?>(null)
        private set
    internal var busy by mutableStateOf(false)
        private set
    internal var clipboardAvailable by mutableStateOf(false)
        private set
    internal var capabilities by mutableIntStateOf(0)
        private set

    fun encode() = CanvasEditAction.encode(saved)

    fun restore(value: String?) {
        dismissAll()
        saved = CanvasEditAction.decode(value)
    }

    internal fun save(order: List<CanvasEditAction>) {
        val next = order.distinct().ifEmpty { CanvasEditAction.defaults }.toMutableList()
        saved.forEachIndexed { index, action ->
            if (action !in menuChoices && action !in next) next.add(index.coerceAtMost(next.size), action)
        }
        saved = next
    }

    internal fun open(input: CanvasInput, at: Offset?) {
        clearSlide()
        val request = ++generation
        anchor = at
        visible = true
        capabilities = 0
        clipboardAvailable = false
        busy = actions.any { it is CanvasEditAction.Clipboard }
        if (busy) input.canvasEditCapabilities { available, flags ->
            if (request != generation) return@canvasEditCapabilities
            busy = false
            clipboardAvailable = available
            capabilities = if (available) flags else 0
        }
    }

    internal fun beginSlide(input: CanvasInput, at: Offset) {
        if (!at.isFinite) return cancelSlide()
        open(input, at)
        sliding = true
    }

    internal fun slide(delta: Offset, density: Float) {
        if (!sliding) return
        if (!delta.isFinite || !density.isFinite() || density <= 0f) return cancelSlide()
        hoverIndex = if (hypot(delta.x, delta.y) > SLIDE_THRESHOLD_DP * density) {
            val degrees = (atan2(delta.y.toDouble(), delta.x.toDouble()) * (180.0 / PI)).toFloat()
            QuickMenuLayout.findHoverIndex(degrees, actions.size.coerceAtMost(CANVAS_MENU_PAGE_SIZE))
        } else -1
    }

    internal fun endSlide(delta: Offset, density: Float): CanvasEditAction? {
        if (!sliding) return null
        val hovered = actions.getOrNull(hoverIndex)
        clearSlide()
        if (!delta.isFinite || !density.isFinite() || density <= 0f) {
            dismiss()
            return null
        }
        // A tap leaves the menu open. Release confirms only a slot highlighted by a previous move.
        if (hovered == null || hypot(delta.x, delta.y) < SLIDE_THRESHOLD_DP * density) return null
        val action = hovered.takeIf { it.enabledInCanvasMenu(busy, capabilities) }
        dismiss()
        return action
    }

    internal fun cancelSlide() {
        if (sliding) dismiss()
    }

    private fun clearSlide() {
        sliding = false
        hoverIndex = -1
    }

    internal fun dismiss() {
        clearSlide()
        generation++
        visible = false
        busy = false
    }

    internal fun customize() {
        if (!visible) return
        dismiss()
        customizing = true
    }

    internal fun dismissAll() {
        dismiss()
        customizing = false
    }
}

internal fun StudioState.openCanvasMenu(input: CanvasInput, at: Offset?, slide: Boolean = false) {
    if (!available(Command.QuickMenu) || canvasMenu.customizing) return
    val anchor = at?.let { layerHit.origin + it }
    if (slide && anchor?.isFinite != true) return
    layerHit.dismiss()
    history.dismiss()
    if (slide && anchor != null) canvasMenu.beginSlide(input, anchor) else canvasMenu.open(input, anchor)
}

fun StudioState.toggleCanvasMenu(input: CanvasInput) {
    if (canvasMenu.visible || canvasMenu.customizing) return canvasMenu.dismissAll()
    if (keyboard.contact) return
    openCanvasMenu(input, keyboard.drag.pointer.takeIf { it.isFinite && keyboard.hasCanvasPoint() })
}

@Composable
internal fun StudioCanvasEditMenu(state: StudioState, execute: (Command) -> Unit, edit: (LayerEdit) -> Unit) {
    val menu = state.canvasMenu
    DisposableEffect(menu) { onDispose { menu.dismissAll() } }
    PaintingCanvasEditMenu(
        actions = menu.actions,
        anchor = menu.anchor,
        capabilities = menu.capabilities,
        busy = menu.busy,
        clipboardAvailable = menu.clipboardAvailable,
        hasSelection = state.document.selection != null,
        visible = menu.visible,
        sliding = menu.sliding,
        hoverIndex = menu.hoverIndex,
        clipboardHint = Res.string.canvas_edit_system_clipboard_hint,
        onAction = { action ->
            if (menu.visible) state.executeCanvasAction(action, execute, edit)
        },
        onDismiss = menu::dismiss,
        onCustomize = menu::customize,
        onPreviewKeyEvent = { event ->
            if (event.type == KeyEventType.KeyUp) {
                state.keyboard.release(event.key)
                false
            } else if (event.studioChord()?.let(state.shortcuts::owner) == Command.QuickMenu) {
                if (state.keyboard.accept(event.key, Command.QuickMenu)) menu.dismiss()
                true
            } else false
        },
    )
    if (menu.customizing) {
        StudioCanvasMenuCustomizeDialog(menu, menu::dismissAll)
    }
}

@Composable
internal fun StudioCanvasMenuCustomizeDialog(menu: StudioCanvasMenu, dismiss: () -> Unit) {
    PaintingCanvasEditMenuCustomizeDialog(menu.actions, menu::save, dismiss, menuChoices)
}

internal fun StudioState.executeCanvasAction(
    action: CanvasEditAction, execute: (Command) -> Unit, edit: (LayerEdit) -> Unit,
) {
    if (busy) return
    fun toggle(item: DockItem) = showPanel(item, !panelVisible(item))
    when (action) {
        CanvasEditAction.Clipboard.CUT -> execute(Command.Cut)
        CanvasEditAction.Clipboard.COPY -> execute(Command.Copy)
        CanvasEditAction.Clipboard.PASTE -> execute(Command.Paste)
        is CanvasEditAction.Shortcut -> when (action.action) {
            QuickAction.LOCK_VIEW -> execute(Command.LockView)
            QuickAction.FLIP_H -> execute(Command.Mirror)
            QuickAction.FLIP_V -> execute(Command.FlipVertical)
            QuickAction.RESET_VIEW -> execute(Command.Fit)
            QuickAction.ZOOM_IN -> execute(Command.ZoomIn)
            QuickAction.ZOOM_OUT -> execute(Command.ZoomOut)
            QuickAction.ROTATE_CCW -> execute(Command.RotateLeft)
            QuickAction.ROTATE_CW -> execute(Command.RotateRight)
            QuickAction.UNDO -> execute(Command.Undo)
            QuickAction.REDO -> execute(Command.Redo)
            QuickAction.TOGGLE_ERASER -> activate(InkAction.ToggleEraser, execute)
            QuickAction.ERASER_MODE -> activate(InkAction.EraserMode, execute)
            QuickAction.LAST_TOOL -> activate(InkAction.ToggleLastTool, execute)
            QuickAction.PICK_COLOR -> tool = StudioTool.Picker
            QuickAction.SWAP_COLOR -> swapColors()
            QuickAction.BRUSH_SIZE_INC -> activate(InkAction.Larger, execute)
            QuickAction.BRUSH_SIZE_DEC -> activate(InkAction.Smaller, execute)
            QuickAction.ALPHA_LOCK -> {
                val current = document.current ?: return
                if (current.supportsHostPixelActions && document.unlocked(document.active)) {
                    edit(LayerEdit.AlphaLock(document.active, !current.alphaLocked))
                }
            }
            QuickAction.NEW_LAYER -> execute(Command.AddLayer)
            QuickAction.DUPLICATE_LAYER -> execute(Command.Duplicate)
            QuickAction.MERGE_DOWN -> execute(Command.MergeDown)
            QuickAction.CLEAR_LAYER -> execute(Command.Clear)
            QuickAction.DISABLE_TOUCH -> execute(Command.DisableTouch)
            QuickAction.TOGGLE_QUICK_COLOR -> toggle(DockItem.QUICK_COLOR)
            QuickAction.TOGGLE_QUICK_OKLCH -> toggle(DockItem.QUICK_OKLCH)
            QuickAction.TOGGLE_QUICK_LAYER -> toggle(DockItem.QUICK_LAYER)
            QuickAction.PAN -> tool = if (tool == StudioTool.Hand) lastTool else StudioTool.Hand
            QuickAction.PLUGIN_WINDOW -> return
        }
    }
}
