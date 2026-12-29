// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.QuickAction
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioCanvasMenuTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false)
        sampling.longPressAction = CanvasLongPress.QuickMenu
        sampling.sensitivity = 5
        shortcuts = shortcuts.assign(Command.QuickMenu, 0, "F4", transfer = true)
    }
    private val menu get() = state.canvasMenu
    private val queries = mutableListOf<(Boolean, Int) -> Unit>()
    private var strokes = 0
    private val input = object : CanvasInput {
        override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float) {
            strokes++
        }
        override fun move(x: Float, y: Float, pressure: Float, time: Long) {}
        override fun up() {}
        override fun cancel() {}
        override fun canvasEditCapabilities(result: (Boolean, Int) -> Unit) { queries += result }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, {}, Modifier.padding(start = 100.dp, top = 100.dp))
        }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun key(key: Key = Key.F4) {
        fun send(type: KeyEventType) = studioKey(state, KeyEvent(key, type), false, { fail() }) {
            assertEquals(Command.QuickMenu, it)
            state.toggleCanvasMenu(input)
        }
        assertTrue(send(KeyEventType.KeyDown))
        send(KeyEventType.KeyUp)
    }

    @Test fun shortcutDefaultsToCenterAndRejectsStaleClipboardQueries() = scene {
        key()
        assertTrue(menu.visible && menu.busy)
        assertNull(menu.anchor)
        key()
        assertFalse(menu.visible)
        sendPointerEvent(PointerEventType.Move, Offset(750f, 475f), type = PointerType.Mouse)
        key()
        assertEquals(Offset(750f, 475f), menu.anchor)
        queries[0](true, 7)
        assertTrue(menu.busy)
        queries[1](true, 5)
        assertFalse(menu.busy)
        assertEquals(5, menu.capabilities)
        key(Key.Escape)
        assertFalse(menu.visible)
        key()
        state.document = state.document.copy(active = -1)
        queries.last()(true, 7)
        assertFalse(menu.visible)
        assertEquals(0, menu.capabilities)
    }

    @Test fun longPressAnchorsAtTheOriginalPointAndLiftDoesNotPaintOrDismiss() = scene {
        val start = Offset(417f, 320f)
        sendPointerEvent(PointerEventType.Press, start, type = PointerType.Touch)
        val time = System.nanoTime()
        while (!menu.visible && System.nanoTime() - time < 3_000_000_000L) {
            Thread.sleep(15)
            render(System.nanoTime() - time).close()
        }
        sendPointerEvent(PointerEventType.Release, Offset(479f, 360f), type = PointerType.Touch)
        assertTrue(menu.visible)
        assertEquals(start, menu.anchor)
        assertFalse(state.keyboard.contact)
        assertEquals(0, strokes)
        assertEquals(1, queries.size)
        menu.customize()
        queries.single()(true, 7)
        assertTrue(menu.customizing)
        assertFalse(menu.visible)
        assertEquals(0, menu.capabilities)
        key(Key.Escape)
        assertFalse(menu.customizing)
    }

    @Test fun disableTouchKeepsPenInputAndCanBeReversed() = scene {
        state.sampling.longPressAction = CanvasLongPress.None
        fun tap(type: PointerType) {
            sendPointerEvent(PointerEventType.Press, Offset(300f, 300f), type = type)
            sendPointerEvent(PointerEventType.Release, Offset(300f, 300f), type = type)
        }
        state.toggleTouch()
        tap(PointerType.Touch)
        assertEquals(0, strokes)
        tap(PointerType.Stylus)
        assertEquals(1, strokes)
        state.toggleTouch()
        tap(PointerType.Touch)
        assertEquals(2, strokes)
    }

    @Test fun unsupportedSlotsRoundTripWithoutExposingDeadActions() {
        menu.restore("quick:redo,quick:plugin_window,quick:undo")
        assertEquals(listOf("quick:redo", "quick:undo"), menu.actions.map { it.id })
        menu.save(menu.actions.reversed())
        assertEquals("quick:undo,quick:plugin_window,quick:redo", menu.encode())
        state.toggleCanvasMenu(input)
        assertTrue(menu.visible)
        assertFalse(menu.busy)
        assertTrue(queries.isEmpty())
    }

    @Test fun actionRoutingUsesExistingLayerAndToolControls() {
        val commands = mutableListOf<Command>()
        val layers = mutableListOf<LayerEdit>()
        fun execute(action: CanvasEditAction) = state.executeCanvasAction(action, { commands += it }, { layers += it })
        fun quick(action: QuickAction) = execute(CanvasEditAction.Shortcut(action))
        CanvasEditAction.defaults.forEach(::execute)
        quick(QuickAction.FLIP_H)
        quick(QuickAction.ALPHA_LOCK)
        quick(QuickAction.NEW_LAYER)
        assertEquals(listOf(Command.Cut, Command.Copy, Command.Paste, Command.Mirror, Command.AddLayer), commands)
        assertEquals(listOf<LayerEdit>(LayerEdit.AlphaLock(0, true)), layers)
        quick(QuickAction.ERASER_MODE)
        assertTrue(state.brushEraseMode)
        quick(QuickAction.PICK_COLOR)
        assertFalse(state.brushEraseMode)
        quick(QuickAction.ERASER_MODE)
        assertEquals(Res.string.toast_eraser_mode_require_brush, state.actions.message)
        quick(QuickAction.PAN)
        assertEquals(StudioTool.Hand, state.tool)
        quick(QuickAction.PAN)
        assertEquals(StudioTool.Picker, state.tool)
        quick(QuickAction.LAST_TOOL)
        assertEquals(StudioTool.Hand, state.tool)
    }
}
