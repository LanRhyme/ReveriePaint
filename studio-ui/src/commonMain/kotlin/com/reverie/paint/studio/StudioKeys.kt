// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.model.SelectionShape
import androidx.compose.ui.input.key.*
import com.reverie.paint.studio.resources.*

internal expect val KeyEvent.temporaryToolTime: Long?

/** A dialog may receive key-up instead of the canvas that handled key-down. */
fun StudioState.cancelShortcutInput() = keyboard.cancel()

/** Called synchronously for an accepted zoom key. Buttons use StudioViewport.zoom instead. */
fun StudioState.zoomFromShortcut(increase: Boolean) = keyboard.zoom(increase)

/** Release captured drags before handling Escape in any panel or in the active tool. */
fun StudioState.cancelShortcutDrag(): Boolean {
    keyboard.taps.cancel()
    keyboard.multiTap.cancel()
    if (canvasMenu.visible || canvasMenu.customizing) {
        canvasMenu.dismissAll()
        return true
    }
    if (layerHit.visible || layerHit.waiting) {
        layerHit.dismiss()
        if (actions.message == Res.string.shortcut_pick_hint) actions.message = null
        return true
    }
    if (!keyboard.zooming && !keyboard.resizing && !keyboard.drag.canDismiss) return false
    keyboard.cancel()
    return true
}

/** Call only from the studio window. Text input, dialogs and active strokes own their keystrokes. */
fun studioKey(
    state: StudioState,
    event: KeyEvent,
    drawing: Boolean,
    cancel: () -> Unit,
    execute: (Command) -> Unit,
): Boolean {
    if (event.type == KeyEventType.KeyUp) {
        val handled = state.keyboard.drag.release(event)
        return state.keyboard.release(event.key, nativeTime = event.temporaryToolTime) || handled
    }
    state.keyboard.taps.cancel()
    state.keyboard.multiTap.cancel()
    if (state.typography.pickerOpen) return false
    if (state.typography.active && event.type == KeyEventType.KeyDown && !drawing && !state.busy) {
        if (event.key == Key.Escape) {
            state.typography.finish(false)
            return true
        }
        if ((event.key == Key.Enter || event.key == Key.NumPadEnter) && (event.isCtrlPressed || !state.editingText)) {
            state.typography.finish(true)
            return true
        }
    }
    if (state.editingText || event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape && state.cancelShortcutDrag()) return true
    if (!state.busy && !state.quickShape.active && state.keyboard.drag.press(event)) return true
    if (event.isAltPressed || event.isMetaPressed) return false
    if (state.shape.active && !state.busy) {
        if (event.key == Key.Escape) {
            state.cancelShape()
            state.keyboard.cancel()
            return true
        }
        if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
            if (!drawing) state.commitShape()
            return true
        }
    }
    if (event.key == Key.Escape && (drawing || state.quickShape.active || state.keyboard.holding)) {
        if (drawing || state.quickShape.active) cancel()
        state.keyboard.cancel()
        return true
    }
    if (state.gradientDraft.active && !drawing && !state.busy) {
        if (event.key == Key.Escape) {
            state.cancelGradient()
            return true
        }
        if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
            state.commitGradient()
            return true
        }
        if (event.studioChord()?.let(state.shortcuts::owner) == Command.Undo) {
            if (state.keyboard.accept(event.key, Command.Undo)) state.cancelGradient()
            return true
        }
    }
    if (state.quickShape.active) {
        if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
            state.quickShape.accept()
            return true
        }
        val key = event.studioChord() ?: return false
        if (state.shortcuts.owner(key) != Command.Undo) return false
        if (state.keyboard.accept(event.key, Command.Undo)) cancel()
        return true
    }
    if (state.busy) return false
    if (drawing) {
        // The shape preview and pointer-up both use the live mode. Keep the general command
        // dispatcher disabled during a gesture, including for moves of an existing selection.
        val selecting = when (state.tool) {
            StudioTool.Select -> state.selectionPreview?.shape == SelectionShape.Rectangle
            StudioTool.SelectEllipse -> state.selectionPreview?.shape == SelectionShape.Ellipse
            else -> false
        }
        if (!selecting) return false
        val command = event.studioChord()?.let(state.shortcuts::owner) as? Command ?: return false
        when (command) {
            Command.ReplaceSelection, Command.AddSelection, Command.SubtractSelection, Command.IntersectSelection ->
                if (state.keyboard.accept(event.key, command)) state.applySelectionShortcut(command)
            else -> return false
        }
        return true
    }
    if (event.key == Key.Escape && !event.isCtrlPressed && !event.isShiftPressed) {
        when {
            state.tool != StudioTool.Brush -> state.tool = StudioTool.Brush
            state.backKeyAction == BackKeyAction.OPEN_SETTINGS -> (state.openWorkspaceMenu ?: return false)()
            state.backKeyAction == BackKeyAction.EXIT -> execute(Command.Home)
            else -> return false
        }
        return true
    }
    val key = event.studioChord() ?: return false
    val binding = state.shortcuts.owner(key) ?: return false
    // Resolve the shared action before tracking temporary key holds, like a directly bound shape.
    val action = if (binding == InkAction.Shapes) state.shape.type.studioTool else binding
    val nativeTime = if (action is StudioTool) event.temporaryToolTime else null
    if (state.keyboard.accept(event.key, action, nativeTime = nativeTime)) state.activate(action, execute)
    return true
}

internal fun StudioState.activate(action: StudioAction, execute: (Command) -> Unit) {
    when (action) {
        is Command -> {
            // A pending stroke can produce a new undo entry before the next UI snapshot.
            when {
                action == Command.FilterCompare || action == Command.FilterReset ->
                    actions.show(Res.string.shortcut_no_filter, Res.drawable.ic_image_adjust)
                (action == Command.SaveSelection || action == Command.AddSelectionMask ||
                    action == Command.CopySelectionNew ||
                    action == Command.CutSelectionNew || action == Command.CopySelectionHere ||
                    action == Command.CutSelectionHere) && !busy && !lasso.active && document.width > 0 &&
                    document.selection == null -> savedSelections.selectionRequired()
                action == Command.Undo || action == Command.Redo || available(action) -> execute(action)
                action == Command.GuideAssist && !busy ->
                    actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_grid)
                !busy && document.blocksVectorGeometry(action) -> actions.vectorInkRasterize(all = true)
                !busy && (action == Command.Transform || action.targetsFilter) &&
                    document.includesVectorTarget(markedLayerIds) ->
                    actions.vectorInkRasterize(all = document.current?.targetsVector != true)
                (action == Command.CopySelectionHere || action == Command.CutSelectionHere ||
                    action == Command.Cut) && layerShortcutReady() && document.current?.targetsVector == true ->
                    actions.vectorInkRasterize()
                (action == Command.FlipLayerH || action == Command.FlipLayerV ||
                    action == Command.FillLayerForeground) && layerShortcutReady() -> {
                    val layer = document.current
                    if (layer?.targetsVector == true && action == Command.FillLayerForeground) {
                        actions.vectorInkRasterize()
                    } else if (document.canDrawVector && document.selection != null) {
                        actions.show(Res.string.vector_ink_selection, Res.drawable.ic_select)
                    } else if (layer != null && !layer.locked && layer.node.hasText && !layer.node.maskSelected) {
                        actions.show(Res.string.toast_text_layer_unsupported_op, Res.drawable.ic_text)
                    } else {
                        actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_grid)
                    }
                }
                (action == Command.EraseSelection || action == Command.AddSelectionMask ||
                    action == Command.SoloLayer || action in layerEditCommands) &&
                    layerShortcutReady() -> actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_grid)
                (action == Command.IncreaseLayerOpacity || action == Command.DecreaseLayerOpacity) &&
                    layerShortcutReady() && !layerOpacity.dragging ->
                    actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_grid)
                action == Command.DeleteLayer && layerShortcutReady() -> {
                    val layer = document.current ?: return
                    val reason = when {
                        layer.isBackground -> Res.string.toast_layer_delete_background
                        !layer.node.maskSelected && !deletesExposure(document.active) &&
                            protectsLastTrack(setOf(document.active)) -> Res.string.timeline_keep_last_track
                        !document.unlocked(document.active) || layer.node.maskLocked -> Res.string.toast_layer_delete_locked
                        else -> Res.string.shortcut_unavailable
                    }
                    actions.show(reason, Res.drawable.ic_trash)
                }
                action.targetsFilter ->
                    actions.show(Res.string.shortcut_unavailable, Res.drawable.ic_image_adjust)
            }
        }
        is StudioTool -> {
            if (action == StudioTool.Zoom && tool == StudioTool.Zoom) restoreTool(previousZoomTool)
            else tool = action
        }
        InkAction.Shapes -> tool = shape.type.studioTool
        InkAction.Swap -> swapColors()
        InkAction.ResetColors -> resetColors()
        InkAction.Smaller, InkAction.Larger -> {
            resizeTip(if (action == InkAction.Larger) 1.25f else 1f / 1.25f)
            toolPreview.show(size = true)
        }
        InkAction.PreviousPreset, InkAction.NextPreset -> stepBrushPreset(if (action == InkAction.NextPreset) 1 else -1)
        InkAction.RotateTipLeft -> rotateBrushTip(-15f)
        InkAction.RotateTipRight -> rotateBrushTip(15f)
        InkAction.ResetTipAngle -> rotateBrushTip(0f)
        InkAction.DecreaseOpacity, InkAction.IncreaseOpacity, InkAction.HalfOpacity, InkAction.FullOpacity -> {
            val value = when (action) {
                InkAction.HalfOpacity -> .5
                InkAction.FullOpacity -> 1.0
                else -> tool.opacityTarget.stepped(toolOpacity, increase = action == InkAction.IncreaseOpacity)
            }
            updateToolOpacity(tool, value)
            toolPreview.show(size = false)
        }
        InkAction.DecreaseFlow, InkAction.IncreaseFlow -> {
            brushFlow = if (action == InkAction.IncreaseFlow) (brushFlow + .1f).coerceAtMost(1f)
            else (brushFlow - .1f).coerceAtLeast(.01f)
            toolPreview.show(size = false, flow = true)
        }
        InkAction.ToggleEraser -> tool = if (tool == StudioTool.Eraser) StudioTool.Brush else StudioTool.Eraser
        InkAction.EraserMode -> toggleBrushEraseMode()
        InkAction.ToggleLastTool -> if (lastTool != tool) {
            if (lastTool.gradient) restoreTool(lastTool) else tool = lastTool
        }
    }
}
