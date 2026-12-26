// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.*

/** Call only from the studio window. Text inputs live in their own modal focus scope. */
fun studioKey(
    state: StudioState,
    event: KeyEvent,
    drawing: Boolean,
    cancel: () -> Unit,
    execute: (Command) -> Unit,
): Boolean {
    if (event.key == Key.Spacebar && event.type == KeyEventType.KeyUp && state.handHeld) {
        state.handHeld = false
        return true
    }
    if (state.editingText) return false
    val key = event.key
    val down = event.type == KeyEventType.KeyDown
    if (key == Key.Spacebar && down && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
        state.handHeld = true
        return true
    }
    if (!down || event.isAltPressed || event.isMetaPressed) return false
    if (key == Key.Escape && drawing) {
        cancel()
        return true
    }
    if (drawing || state.busy) return false
    val command = when {
        event.isCtrlPressed && event.isShiftPressed -> when (key) {
            Key.N -> Command.AddLayer
            Key.S -> Command.SaveAs
            Key.E -> Command.Export
            Key.Z -> Command.Redo
            Key.Equals, Key.Plus -> Command.ZoomIn
            else -> null
        }
        event.isCtrlPressed -> when (key) {
            Key.N -> Command.New
            Key.O -> Command.Open
            Key.S -> Command.Save
            Key.Q -> Command.Close
            Key.Z -> Command.Undo
            Key.Y -> Command.Redo
            Key.A -> Command.SelectAll
            Key.C -> Command.Copy
            Key.D -> Command.Deselect
            Key.X -> Command.Cut
            Key.V -> Command.Paste
            Key.J -> Command.Duplicate
            Key.E -> Command.MergeDown
            Key.I -> Command.Invert
            Key.Equals, Key.Plus, Key.NumPadAdd -> Command.ZoomIn
            Key.Minus, Key.NumPadSubtract -> Command.ZoomOut
            Key.Zero, Key.NumPad0 -> Command.Fit
            Key.One, Key.NumPad1 -> Command.ActualSize
            else -> null
        }
        event.isShiftPressed -> null
        else -> when (key) {
            Key.Delete -> Command.Clear
            Key.F1 -> Command.Shortcuts
            Key.F11 -> Command.FullScreen
            Key.M -> Command.Mirror
            Key.Four, Key.NumPad4 -> Command.RotateLeft
            Key.Six, Key.NumPad6 -> Command.RotateRight
            else -> null
        }
    }
    if (command != null) {
        // A pending stroke can produce a new undo entry before the next UI snapshot.
        if (command == Command.Undo || command == Command.Redo || state.available(command)) execute(command)
        return true
    }
    if (event.isCtrlPressed || event.isShiftPressed) return false
    when (key) {
        Key.B -> state.tool = StudioTool.Brush
        Key.E -> state.tool = StudioTool.Eraser
        Key.F -> state.tool = StudioTool.Fill
        Key.I -> state.tool = StudioTool.Picker
        Key.L -> state.tool = StudioTool.Line
        Key.R -> state.tool = StudioTool.Rectangle
        Key.O -> state.tool = StudioTool.Ellipse
        Key.H -> state.tool = StudioTool.Hand
        Key.S -> state.tool = StudioTool.Select
        Key.V -> state.tool = StudioTool.Move
        Key.X -> state.selectColor(state.previousColor)
        Key.LeftBracket -> state.diameter = (state.diameter / 1.2f).coerceAtLeast(1f)
        Key.RightBracket -> state.diameter = (state.diameter * 1.2f).coerceAtMost(512f)
        else -> return false
    }
    return true
}
