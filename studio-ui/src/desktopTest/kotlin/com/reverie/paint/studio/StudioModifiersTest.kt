// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerKind
import com.reverie.paint.model.GradientHandleId
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.shortcut_unavailable
import com.reverie.paint.studio.resources.toast_text_layer_unsupported_op
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.resources.toast_layer_delete_background
import com.reverie.paint.studio.resources.toast_eraser_mode_require_brush
import com.reverie.paint.studio.resources.toast_selection_required
import kotlin.test.*

class StudioModifiersTest {
    private val state = StudioState()
    private val keyboard = state.keyboard
    private var cancelled = false

    @Test fun swapAndResetUseTheIndependentSecondaryAndDoNotRepeatOrStealTextInput() {
        state.secondaryColor = Color.Blue
        state.selectColor(Color.Green)
        state.selectColor(Color.Red)
        assertTrue(send(Key.X))
        assertTrue(send(Key.X))
        assertEquals(Color.Blue, state.color)
        assertEquals(Color.Red, state.secondaryColor)
        assertEquals(Color.Red, state.previousColor)
        send(Key.X, release = true)
        state.editingText = true
        assertFalse(send(Key.D))
        state.editingText = false
        assertFalse(send(Key.D, drawing = true))
        assertEquals(Color.Blue, state.color)
        assertTrue(send(Key.D))
        assertEquals(Color.Black, state.color)
        assertEquals(Color.White, state.secondaryColor)
        assertEquals(Color.Blue, state.previousColor)
        assertNotNull(state.actions.message)
        assertFalse(state.document.modified)
    }

    private fun send(key: Key, release: Boolean = false, ctrl: Boolean = false, drawing: Boolean = false): Boolean {
        val event = KeyEvent(key, if (release) KeyEventType.KeyUp else KeyEventType.KeyDown, isCtrlPressed = ctrl)
        return studioKey(state, event, drawing, { cancelled = true }) { fail("Unexpected command") }
    }

    @Test fun savingWithoutASelectionShowsOneNoticePerPressAndRespectsInputGuards() {
        state.document = StudioDocument(64, 32, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false)
        state.shortcuts = StudioShortcuts.decode("selection_save\tF8")
        val saved = state.savedSelections
        assertFalse(state.available(Command.SaveSelection))
        state.editingText = true
        assertFalse(send(Key.F8))
        state.editingText = false
        state.busy = true
        assertFalse(send(Key.F8))
        state.busy = false
        assertFalse(send(Key.F8, drawing = true))
        assertTrue(state.lasso.addVertex(state.document, Offset(1f, 1f)))
        assertTrue(send(Key.F8))
        send(Key.F8, release = true)
        assertNull(saved.notice)
        state.lasso.clear()

        repeat(2) { index ->
            assertTrue(send(Key.F8))
            assertTrue(send(Key.F8))
            send(Key.F8, release = true)
            assertEquals(Res.string.toast_selection_required, saved.notice)
            assertEquals(index + 1L, saved.serial)
        }
        assertFalse(saved.open)
        assertTrue(saved.items.isEmpty())
    }

    @Test fun tapKeepsToolWhereasHoldingAndCancellingRestoreItUnlessManuallyChanged() {
        state.shortcutBehavior = ShortcutBehavior(threshold = 420)
        fun press(key: Key, tool: StudioTool) {
            assertTrue(keyboard.accept(key, tool, 100))
            state.tool = tool
        }
        press(Key.E, StudioTool.Eraser)
        assertTrue(keyboard.release(Key.E, 519))
        assertEquals(StudioTool.Eraser, state.tool)
        press(Key.B, StudioTool.Brush)
        assertTrue(keyboard.release(Key.B, 520))
        assertEquals(StudioTool.Eraser, state.tool)
        press(Key.B, StudioTool.Brush)
        state.tool = StudioTool.Fill
        keyboard.release(Key.B, 950)
        assertEquals(StudioTool.Fill, state.tool)
        assertTrue(send(Key.E))
        assertTrue(send(Key.Escape, drawing = true))
        assertTrue(cancelled)
        assertEquals(StudioTool.Fill, state.tool)
        assertFalse(keyboard.holding)
        state.shortcutBehavior = ShortcutBehavior(holdTemporary = false)
        press(Key.E, StudioTool.Eraser)
        keyboard.release(Key.E, 2000)
        assertEquals(StudioTool.Eraser, state.tool)
    }

    @Test fun temporaryToolsAndOneShotSelectionMovesRestoreTheExactGradientShape() {
        state.tool = StudioTool.LinearGradient
        for (kind in 2..4) {
            val original = StudioGradient(kind = kind, repeat = 2, reverse = true, opacity = .45f)
            state.gradient = original
            assertTrue(send(Key.E))
            assertEquals(StudioTool.Eraser, state.tool)
            assertTrue(send(Key.Escape))
            assertEquals(StudioTool.LinearGradient, state.tool)
            assertEquals(original, state.gradient)

            state.tool = StudioTool.Move
            state.restoreTool(StudioTool.LinearGradient)
            assertEquals(original, state.gradient)

            for (temporary in listOf(StudioTool.RadialGradient, StudioTool.LinearGradient)) {
                assertTrue(keyboard.accept(Key.G, temporary, 100))
                state.activate(temporary) { fail("Unexpected command") }
                assertEquals(if (temporary == StudioTool.RadialGradient) 1 else 0, state.gradient.kind)
                keyboard.down(temporary)
                assertTrue(keyboard.release(Key.G, 200))
                keyboard.up()
                assertEquals(original, state.gradient)
            }
        }
    }

    @Test fun cancellingAHeldToolInsideThePickerKeepsItsPreviousGradient() {
        state.tool = StudioTool.LinearGradient
        state.gradient = StudioGradient(kind = 4)
        state.finishPicker(state.tool, StudioTool.Picker)
        assertEquals(StudioTool.Picker, state.tool)
        assertTrue(send(Key.E))
        state.cancelShortcutInput()
        assertEquals(StudioTool.Picker, state.tool)
        assertEquals(StudioTool.LinearGradient, state.sampling.previousTool)
        state.finishPicker(state.tool, state.sampling.previousTool)
        assertEquals(4, state.gradient.kind)

        state.tool = StudioTool.Picker
        state.tool = StudioTool.Brush
        state.finishPicker(StudioTool.Picker, StudioTool.LinearGradient)
        assertEquals(StudioTool.Brush, state.tool)
    }

    @Test fun switchingToLinearDeliberatelyOrEditingTheTemporaryGradientKeepsTheNewShape() {
        state.tool = StudioTool.LinearGradient
        state.gradient = StudioGradient(kind = 4)
        assertTrue(send(Key.E))
        StudioToolbarEntry.Tool(StudioTool.LinearGradient).activate(state) { fail("Unexpected command") }
        state.cancelShortcutInput()
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertEquals(0, state.gradient.kind)

        state.gradient = StudioGradient(kind = 3)
        assertTrue(keyboard.accept(Key.G, StudioTool.LinearGradient, 100))
        state.tool = StudioTool.LinearGradient
        keyboard.release(Key.G, 101)
        assertEquals(0, state.gradient.kind)

        state.tool = StudioTool.Brush
        assertTrue(keyboard.accept(Key.G, StudioTool.LinearGradient, 200))
        state.tool = StudioTool.LinearGradient
        state.gradient = StudioGradient(kind = 2)
        keyboard.release(Key.G, 1200)
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertEquals(2, state.gradient.kind)
    }

    @Test fun openingAModalRestoresAHeldToolAndIgnoresItsLateKeyUp() {
        state.tool = StudioTool.Lasso
        assertTrue(keyboard.accept(Key.E, StudioTool.Eraser, 100))
        state.tool = StudioTool.Eraser
        state.cancelShortcutInput()
        assertEquals(StudioTool.Lasso, state.tool)
        state.tool = StudioTool.Fill
        keyboard.release(Key.E, 900)
        assertEquals(StudioTool.Fill, state.tool)
    }

    @Test fun releasingModifierBeforeKeyAndEnteringTextCannotLeaveAToolCaptured() {
        state.shortcuts = state.shortcuts.assign(StudioTool.Eraser, 0, "Ctrl+E", transfer = true)
        assertTrue(send(Key.E, ctrl = true))
        assertEquals(StudioTool.Eraser, state.tool)
        keyboard.down(state.tool)
        keyboard.up()
        state.editingText = true
        assertFalse(send(Key.CtrlLeft, release = true))
        assertTrue(send(Key.E, release = true))
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(send(Key.E, ctrl = true))
        assertFalse(send(Key.Delete))
        assertFalse(send(Key.Backspace))
        assertFalse(send(Key.Spacebar))
        assertFalse(state.handHeld)
    }

    @Test fun flipShortcutRejectsProtectedRowsAndTextButCanTargetAnAttachedMask() {
        val ink = StudioLayer(1, "Ink", true, false, 255)
        val text = ink.copy(node = LayerNode(textItems = listOf(TypographyConfig(text = "A"))))
        state.document = StudioDocument(32, 32, listOf(ink), 0, false, false, false)
        state.shortcuts = StudioShortcuts.decode("layer_flip_h\tF5")
        for (protected in listOf(ink.copy(locked = true), ink.copy(isBackground = true), text)) {
            state.document = state.document.copy(layers = listOf(protected))
            assertTrue(send(Key.F5))
            send(Key.F5, release = true)
            assertEquals(
                if (protected == text) Res.string.toast_text_layer_unsupported_op else Res.string.shortcut_unavailable,
                state.actions.message,
            )
        }
        val masked = text.copy(node = text.node.copy(maskSelected = true, maskEnabled = true))
        state.document = state.document.copy(layers = listOf(masked))
        assertTrue(state.available(Command.FlipLayerH))
        state.editingText = true
        assertFalse(send(Key.F5))
        assertFalse(state.available(Command.FlipLayerH))
    }

    @Test fun foregroundFillShortcutTargetsTheFocusedMaskWithoutOverwritingText() {
        val command = Command.FillLayerForeground
        assertTrue(StudioShortcuts.Default.keys(command).isEmpty())
        val bindings = StudioShortcuts.decode("layer_fill_fg\tF5")
        state.shortcuts = StudioShortcuts.decode(bindings.encode())
        assertEquals(command, state.shortcuts.owner("F5"))
        val text = StudioLayer(1, "Text", true, false, 255, node = LayerNode(
            textItems = listOf(TypographyConfig(text = "A")), maskEnabled = true,
        ))
        state.document = StudioDocument(32, 32, listOf(text), 0, false, false, false)
        val calls = mutableListOf<Command>()
        fun press() {
            repeat(2) { assertTrue(studioKey(state, KeyEvent(Key.F5, KeyEventType.KeyDown), false, {}, calls::add)) }
            send(Key.F5, release = true)
        }
        press()
        assertTrue(calls.isEmpty())
        assertEquals(Res.string.toast_text_layer_unsupported_op, state.actions.message)
        val mask = text.copy(node = text.node.copy(maskSelected = true))
        state.document = state.document.copy(layers = listOf(mask))
        press()
        assertEquals(listOf(command), calls)
        state.document = state.document.copy(layers = listOf(text.copy(isBackground = true, node = LayerNode())))
        press()
        assertEquals(listOf(command), calls)
        assertEquals(Res.string.shortcut_unavailable, state.actions.message)
        state.editingText = true
        assertFalse(send(Key.F5))
    }

    @Test fun visibilityUsesAndroidDefaultAndOtherLayerActionsAreAssignableOncePerPress() {
        val row = StudioLayer(1, "Ink", true, false, 255)
        state.document = StudioDocument(32, 24, listOf(row), 0, false, false, false)
        val calls = mutableListOf<Command>()
        fun press(key: Key, ctrl: Boolean = false) {
            repeat(2) {
                val event = KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl)
                assertTrue(studioKey(state, event, false, {}, calls::add))
            }
            send(key, release = true, ctrl = ctrl)
        }
        press(Key.H, ctrl = true)
        assertEquals(listOf(Command.ToggleLayerVisibility), calls)
        state.editingText = true
        assertFalse(send(Key.H, ctrl = true))
        state.editingText = false
        val bindings = StudioShortcuts.decode(
            "layer_lock\tF5\nlayer_alpha_lock\tF6\nlayer_solo\tF7\nlayer_stamp\tF8\nlayer_add_mask\tF9",
        )
        state.shortcuts = StudioShortcuts.decode(bindings.encode())
        listOf(Key.F5, Key.F6, Key.F7, Key.F8, Key.F9).forEach { press(it) }
        assertEquals(
            listOf(Command.ToggleLayerVisibility, Command.ToggleLayerLock, Command.ToggleAlphaLock,
                Command.SoloLayer, Command.StampVisible, Command.AddMask),
            calls,
        )
    }

    @Test fun layerPropertyBindingsFollowTheFocusedPlaneAndNeverRepeatOnHold() {
        val paper = StudioLayer(1, "Paper", true, true, 255, isBackground = true)
        val ink = StudioLayer(2, "Ink", true, false, 255, node = LayerNode(maskEnabled = true))
        val mask = ink.copy(node = ink.node.copy(maskSelected = true))
        val bindings = StudioShortcuts.decode("layer_clip\tF5\nlayer_inherit\tF6\nlayer_mask_apply\tF8")
        state.shortcuts = StudioShortcuts.decode(bindings.encode())
        val calls = mutableListOf<Command>()
        fun press(key: Key, command: Command, target: StudioLayer, allowed: Boolean) {
            val layers = if (target.isBackground) listOf(target) else listOf(paper, target)
            state.document = StudioDocument(32, 32, layers, layers.lastIndex, false, false, false)
            assertTrue(command.defaults.isEmpty())
            assertEquals(allowed, state.available(command))
            calls.clear()
            val revision = state.actions.revision
            repeat(2) {
                assertTrue(studioKey(state, KeyEvent(key, KeyEventType.KeyDown), false, {}, calls::add))
            }
            send(key, release = true)
            assertEquals(if (allowed) listOf(command) else emptyList(), calls)
            if (!allowed) {
                assertEquals(revision + 1, state.actions.revision)
                assertEquals(Res.string.shortcut_unavailable, state.actions.message)
            }
        }
        for ((key, command) in listOf(Key.F5 to Command.ClipLayer, Key.F6 to Command.InheritAlpha)) {
            press(key, command, ink, true)
            press(key, command, mask, false)
            press(key, command, ink.copy(locked = true), false)
            press(key, command, paper, false)
        }
        press(Key.F8, Command.ApplyMask, ink, false)
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill)) {
            val fillMask = mask.copy(node = mask.node.copy(kind = kind, argument = -1))
            press(Key.F8, Command.ApplyMask, fillMask, true)
            press(Key.F8, Command.ApplyMask, fillMask.copy(alphaLocked = true), false)
            press(Key.F8, Command.ApplyMask, fillMask.copy(node = fillMask.node.copy(maskSelected = false)), false)
        }
        press(Key.F8, Command.ApplyMask, mask, true)
        state.editingText = true
        assertFalse(send(Key.F8))
        state.editingText = false
        state.gradientDraft.begin(Offset(4f, 4f), GradientHandleId.NONE)
        assertFalse(state.available(Command.ApplyMask))
        assertTrue(send(Key.F8))
        assertTrue(state.gradientDraft.active)
    }

    @Test fun layerPropertyShortcutsRespectGroupBoundariesAndMaskLocks() {
        val paper = StudioLayer(1, "Paper", true, false, 255, isBackground = true)
        val child = StudioLayer(2, "Ink", true, false, 255, node = LayerNode(depth = 1))
        val group = StudioLayer(3, "Folder", true, false, 255, node = LayerNode(LayerKind.Group))
        state.document = StudioDocument(32, 32, listOf(paper, child, group), 1, false, false, false)
        assertFalse(state.available(Command.ClipLayer))
        assertTrue(state.available(Command.InheritAlpha))
        state.document = state.document.copy(layers = listOf(paper, child, group.copy(locked = true)))
        assertFalse(state.available(Command.InheritAlpha))
        state.document = state.document.copy(active = 0)
        val node = LayerNode(maskEnabled = true, maskSelected = true)
        val mask = child.copy(node = node)
        for (protected in listOf(
            mask.copy(locked = true), mask.copy(alphaLocked = true), mask.copy(node = node.copy(maskLocked = true)),
            mask.copy(node = node.copy(maskEnabled = false)),
            mask.copy(node = node.copy(textItems = listOf(TypographyConfig(text = "A")))),
        )) {
            state.document = state.document.copy(layers = listOf(protected))
            assertFalse(state.available(Command.ApplyMask))
        }
        state.document = state.document.copy(layers = listOf(mask))
        assertTrue(state.available(Command.ApplyMask))
        val inherited = child.copy(node = LayerNode(alpha = LayerAlpha.Inherit))
        state.document = state.document.copy(layers = listOf(inherited))
        assertTrue(state.available(Command.InheritAlpha))
    }

    @Test fun layerNavigationRepeatsSlowlyWhileStructuralChangesOnlyRunOnce() {
        val ink = StudioLayer(1, "Ink", true, false, 255)
        state.document = StudioDocument(32, 32, listOf(ink, ink.copy(id = 2), ink.copy(id = 3)), 1,
            false, false, false)
        state.shortcuts = StudioShortcuts.decode("layer_prev\tF5\nlayer_next\tF6\nlayer_move_up\tF7")
        for ((key, command) in listOf(Key.F5 to Command.PreviousLayer, Key.F6 to Command.NextLayer,
            Key.F7 to Command.MoveLayerUp)) {
            val calls = mutableListOf<Command>()
            assertTrue(studioKey(state, KeyEvent(key, KeyEventType.KeyDown), false, {}, calls::add))
            assertEquals(listOf(command), calls)
            send(key, release = true)
            assertTrue(keyboard.accept(key, command, 100))
            assertFalse(keyboard.accept(key, command, 299))
            assertEquals(command != Command.MoveLayerUp, keyboard.accept(key, command, 300))
            keyboard.release(key, 301)
        }
    }

    @Test fun layerOpacityShortcutsRepeatAtTheFastIntervalUnlessDisabled() {
        val ink = StudioLayer(1, "Ink", true, false, 128)
        state.document = StudioDocument(32, 32, listOf(ink), 0, false, false, false)
        state.shortcuts = StudioShortcuts.decode("layer_opacity_inc\tF5\nlayer_opacity_dec\tF6")
        val keys = listOf(Key.F5 to Command.IncreaseLayerOpacity, Key.F6 to Command.DecreaseLayerOpacity)
        for ((key, command) in keys) {
            assertTrue(command.defaults.isEmpty())
            val calls = mutableListOf<Command>()
            assertTrue(studioKey(state, KeyEvent(key, KeyEventType.KeyDown), false, {}, calls::add))
            assertEquals(listOf(command), calls)
            send(key, release = true)
            state.shortcutBehavior = ShortcutBehavior(autoRepeat = true)
            assertTrue(keyboard.accept(key, command, 100))
            assertFalse(keyboard.accept(key, command, 149))
            assertTrue(keyboard.accept(key, command, 150))
            state.shortcutBehavior = ShortcutBehavior(autoRepeat = false)
            assertFalse(keyboard.accept(key, command, 500))
            keyboard.release(key, 501)
        }
    }

    @Test fun layerOpacityShortcutsRespectTargetLocksTextInputAndSliderPreviews() {
        val ink = StudioLayer(1, "Ink", true, false, 128, node = LayerNode(maskEnabled = true))
        val group = StudioLayer(2, "Group", true, false, 128, node = LayerNode(LayerKind.Group))
        state.shortcuts = StudioShortcuts.decode("layer_opacity_dec\tF6")
        fun checkTarget(allowed: Boolean, vararg layers: StudioLayer) {
            state.document = StudioDocument(32, 32, layers.toList(), 0, false, false, false)
            assertEquals(allowed, state.available(Command.IncreaseLayerOpacity))
            assertEquals(allowed, state.available(Command.DecreaseLayerOpacity))
            if (allowed) return
            val revision = state.actions.revision
            assertTrue(send(Key.F6))
            send(Key.F6, release = true)
            assertEquals(revision + 1, state.actions.revision)
            assertEquals(Res.string.shortcut_unavailable, state.actions.message)
        }
        checkTarget(false, ink.copy(isBackground = true, node = LayerNode()))
        checkTarget(false, ink.copy(locked = true))
        checkTarget(false, ink.copy(node = ink.node.copy(depth = 1)), group.copy(locked = true))
        val mask = ink.node.copy(maskSelected = true)
        checkTarget(true, ink.copy(node = mask))
        checkTarget(true, ink.copy(node = mask.copy(maskEnabled = false)))
        checkTarget(false, ink.copy(node = mask.copy(maskLocked = true)))
        checkTarget(false, ink.copy(node = mask, locked = true))
        checkTarget(true, group)
        checkTarget(true, ink.copy(visible = false))
        checkTarget(true, ink)
        state.editingText = true
        assertFalse(send(Key.F6))
        state.editingText = false
        val drag = state.layerOpacity.begin(0, ink.id)
        drag.change(96)
        assertFalse(state.available(Command.DecreaseLayerOpacity))
        send(Key.F6)
        assertTrue(state.layerOpacity.dragging)
        assertEquals(96, drag.value)
        drag.cancel()
        assertTrue(state.available(Command.DecreaseLayerOpacity))
    }

    @Test fun deleteDoesNotRepeatAcrossLayersOrFallThroughToTheBackground() {
        val paper = StudioLayer(1, "Paper", true, true, 255, isBackground = true)
        val first = StudioLayer(2, "A", true, false, 255)
        val other = first.copy(id = 3, name = "B")
        state.document = StudioDocument(32, 32, listOf(paper, first, other), 2, false, false, false)
        val calls = mutableListOf<Command>()
        fun key(type: KeyEventType) =
            studioKey(state, KeyEvent(Key.Delete, type), false, {}, calls::add)
        assertTrue(key(KeyEventType.KeyDown))
        state.document = state.document.copy(layers = listOf(paper, first), active = 1)
        assertTrue(key(KeyEventType.KeyDown))
        assertEquals(listOf(Command.DeleteLayer), calls)
        key(KeyEventType.KeyUp)
        assertTrue(key(KeyEventType.KeyDown))
        assertEquals(2, calls.size)
        key(KeyEventType.KeyUp)
        state.document = state.document.copy(active = 0)
        assertTrue(key(KeyEventType.KeyDown))
        assertEquals(2, calls.size)
        assertEquals(Res.string.toast_layer_delete_background, state.actions.message)
    }

    @Test fun discreteActionsNeverRepeatAndContinuousActionsRespectIntervalsAndTheSwitch() {
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 0))
        assertFalse(keyboard.accept(Key.Z, Command.Undo, 199))
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 200))
        assertTrue(keyboard.accept(Key.RightBracket, InkAction.Larger, 201))
        assertFalse(keyboard.accept(Key.RightBracket, InkAction.Larger, 250))
        assertTrue(keyboard.accept(Key.RightBracket, InkAction.Larger, 251))
        assertTrue(keyboard.accept(Key.N, Command.AddLayer, 360))
        assertFalse(keyboard.accept(Key.N, Command.AddLayer, 1000))
        state.shortcutBehavior = ShortcutBehavior(autoRepeat = false)
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 1100))
        assertFalse(keyboard.accept(Key.Z, Command.Undo, 1500))
        keyboard.release(Key.Z, 1600)
        assertTrue(keyboard.accept(Key.Z, Command.Undo, 1700))
    }

    @Test fun brushEraseModeBindingDoesNotSelectTheEraserOrRepeatOnHold() {
        assertTrue(InkAction.EraserMode.defaults.isEmpty())
        assertTrue(InkAction.ToggleLastTool.defaults.isEmpty())
        val scheme = StudioShortcuts.decode("eraser_mode\tF5\ntoggle_last_tool\tF6")
        state.shortcuts = StudioShortcuts.decode(scheme.encode())
        assertEquals(InkAction.EraserMode, state.shortcuts.owner("F5"))
        assertEquals(InkAction.ToggleLastTool, state.shortcuts.owner("F6"))
        assertEquals(InkAction.ToggleEraser, state.shortcuts.owner("PageDown"))
        assertTrue(send(Key.F5))
        assertTrue(send(Key.F5))
        assertTrue(state.brushEraseMode)
        assertEquals(StudioTool.Brush, state.tool)
        send(Key.F5, release = true)
        assertTrue(send(Key.B))
        send(Key.B, release = true)
        assertFalse(state.brushEraseMode)
        assertTrue(send(Key.PageDown))
        send(Key.PageDown, release = true)
        assertTrue(send(Key.F5))
        send(Key.F5, release = true)
        assertFalse(state.brushEraseMode)
        assertEquals(StudioTool.Eraser, state.tool)
        assertEquals(Res.string.toast_eraser_mode_require_brush, state.actions.message)
    }

    @Test fun lastToolBindingRestoresTheRampAndRespectsTextAndContactGuards() {
        state.shortcuts = StudioShortcuts.decode("eraser_mode\tF5\ntoggle_last_tool\tF6")
        state.tool = StudioTool.LinearGradient
        state.gradient = state.gradient.copy(kind = 4)
        state.tool = StudioTool.Brush
        state.editingText = true
        assertFalse(send(Key.F6))
        assertFalse(send(Key.F5))
        state.editingText = false
        assertFalse(send(Key.F6, drawing = true))
        assertFalse(send(Key.F5, drawing = true))
        keyboard.down(StudioTool.Hand)
        assertFalse(keyboard.accept(Key.F6, InkAction.ToggleLastTool))
        assertFalse(keyboard.accept(Key.F5, InkAction.EraserMode))
        keyboard.up()
        assertTrue(send(Key.F6))
        assertTrue(send(Key.F6))
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertEquals(4, state.gradient.kind)
        send(Key.F6, release = true)
        assertTrue(send(Key.F6))
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(state.brushEraseMode)
    }

    @Test fun opacityStepsAndToggleRespectRepeatTextAndDrawingGuards() {
        state.opacity = .4f
        state.eraser.opacity = .65f
        state.tool = StudioTool.Fill
        assertTrue(send(Key.LeftBracket, ctrl = true))
        send(Key.CtrlLeft, release = true)
        send(Key.LeftBracket, release = true)
        assertEquals(.9, state.sampling.fill.opacity, .00001)
        assertEquals(.4f, state.opacity)
        assertTrue(state.toolPreview.visible)
        assertTrue(send(Key.PageDown))
        assertTrue(send(Key.PageDown))
        assertEquals(StudioTool.Eraser, state.tool)
        assertFalse(state.toolPreview.visible)
        send(Key.PageDown, release = true)
        assertTrue(send(Key.RightBracket, ctrl = true))
        send(Key.RightBracket, release = true)
        assertEquals(.75f, state.opacity, .00001f)
        assertTrue(send(Key.PageDown))
        send(Key.PageDown, release = true)
        assertEquals(StudioTool.Brush, state.tool)
        assertFalse(send(Key.RightBracket, ctrl = true, drawing = true))
        assertFalse(send(Key.PageDown, drawing = true))
        keyboard.down(StudioTool.Hand)
        assertFalse(keyboard.accept(Key.PageDown, InkAction.ToggleEraser))
        keyboard.up()
        state.editingText = true
        assertFalse(send(Key.LeftBracket, ctrl = true))
        assertFalse(send(Key.PageDown))
        assertEquals(.4f, state.opacity, .00001f)
        assertEquals(.75f, state.eraser.opacity, .00001f)
        assertEquals(StudioTool.Brush, state.tool)
        state.editingText = false
        assertTrue(keyboard.accept(Key.LeftBracket, InkAction.DecreaseOpacity, 100))
        assertFalse(keyboard.accept(Key.LeftBracket, InkAction.DecreaseOpacity, 149))
        assertTrue(keyboard.accept(Key.LeftBracket, InkAction.DecreaseOpacity, 150))
        state.cancelShortcutInput()
        assertFalse(state.toolPreview.visible)
    }

    @Test fun threeOpacityShortcutsGiveExactlyTheSameInkAsSeventyPercent() {
        state.opacity = .7f
        val expected = state.ink
        state.opacity = 1f
        repeat(3) {
            assertTrue(send(Key.LeftBracket, ctrl = true))
            send(Key.LeftBracket, release = true)
        }
        assertEquals(.7f, state.opacity)
        assertEquals(expected, state.ink)
        assertEquals(179, state.ink ushr 24)
    }

    @Test fun opacityFollowsTheActiveToolAndIgnoresLateSamplesAfterSwitching() {
        state.tool = StudioTool.RadialGradient
        repeat(12) {
            assertTrue(send(Key.LeftBracket, ctrl = true))
            send(Key.LeftBracket, release = true)
        }
        assertEquals(.01f, state.gradient.opacity)
        state.tool = StudioTool.LinearGradient
        assertEquals(.01, state.toolOpacity, .00001)
        state.tool = StudioTool.Fill
        state.updateToolOpacity(StudioTool.RadialGradient, .7)
        assertEquals(1.0, state.sampling.fill.opacity)
        state.updateToolOpacity(StudioTool.Fill, 0.0)
        assertEquals(0.0, state.toolOpacity)
        state.tool = StudioTool.Brush
        assertEquals(1.0, state.toolOpacity)
        state.shortcuts = state.shortcuts.assign(InkAction.DecreaseOpacity, 0, "F6")
        assertFalse(send(Key.LeftBracket, ctrl = true))
        assertTrue(send(Key.F6))
        assertEquals(.9f, state.opacity, .00001f)
    }

    @Test fun fillSliderPreviewsOnTheCanvasAndReleasesWithoutChangingBrushOpacity() {
        state.tool = StudioTool.Fill
        state.color = Color.Red
        state.opacity = .3f
        state.appearance.speed = UiAnimationSpeed.OFF
        val rail = ImageComposeScene(400, 48) { StudioSliders(state, RailFlow(false, 1)) }
        val overlay = ImageComposeScene(336, 336) { StudioToolPreviewOverlay(state) }
        var time = 0L
        fun render(): Color {
            Snapshot.sendApplyNotifications()
            rail.render(time).close()
            val center = overlay.render(time).use { it.toComposeImageBitmap().toPixelMap()[168, 168] }
            time += 16_000_000L
            return center
        }
        fun pointer(type: PointerEventType, x: Float) {
            rail.sendPointerEvent(
                type, Offset(x, 24f), type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            )
        }
        try {
            repeat(3) { render() }
            pointer(PointerEventType.Press, 375f)
            pointer(PointerEventType.Move, 295f)
            repeat(3) { render() }
            assertTrue(state.toolPreview.pinned)
            assertFalse(state.toolPreview.size)
            assertTrue(state.toolOpacity in 0.25..0.75)
            assertEquals(.3f, state.opacity)
            val swatch = render()
            assertTrue(swatch.red > swatch.green && swatch.alpha == 1f)
            pointer(PointerEventType.Release, 295f)
            assertFalse(state.toolPreview.pinned)
            state.cancelShortcutInput()
            repeat(3) { render() }
            assertEquals(0f, render().alpha)
        } finally {
            overlay.close()
            rail.close()
        }
    }

    @Test fun canvasDefersRestorationUntilPointerUpAndClearsCapturesWhenFocusIsLost() {
        state.document = StudioDocument(256, 256, emptyList(), -1, false, false, false)
        var focused by mutableStateOf(true)
        val window = object : WindowInfo { override val isWindowFocused get() = focused }
        var toolAtEnd: StudioTool? = null
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                assertEquals(StudioTool.Eraser, tool)
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() { toolAtEnd = state.tool }
            override fun cancel() { cancelled = true }
        }
        val scene = ImageComposeScene(400, 400) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                StudioCanvas(state, input, {})
            }
        }
        var frame = 0L
        fun render() = repeat(3) {
            Snapshot.sendApplyNotifications()
            scene.render(frame++ * 16_000_000L).close()
        }
        fun down() {
            send(Key.E)
            scene.sendPointerEvent(
                PointerEventType.Press, Offset(200f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary,
            )
        }
        try {
            render()
            down()
            assertTrue(send(Key.E, release = true, drawing = true))
            assertEquals(StudioTool.Eraser, state.tool)
            scene.sendPointerEvent(
                PointerEventType.Release, Offset(200f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(), button = PointerButton.Primary,
            )
            assertEquals(StudioTool.Eraser, toolAtEnd)
            assertEquals(StudioTool.Brush, state.tool)
            down()
            focused = false
            render()
            assertTrue(cancelled)
            assertEquals(StudioTool.Brush, state.tool)
            assertFalse(keyboard.holding)
        } finally {
            scene.close()
        }
    }
}
