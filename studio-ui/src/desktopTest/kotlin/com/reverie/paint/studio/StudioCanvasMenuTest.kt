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
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.PenTilt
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
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            strokes++
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) {}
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

    @Test fun slideRequiresAMoveOutsideTheDensityScaledThresholdAndReleasesTheHighlightedSlot() {
        val undo = CanvasEditAction.Shortcut(QuickAction.UNDO)
        val redo = CanvasEditAction.Shortcut(QuickAction.REDO)
        menu.save(listOf(undo, redo))
        state.layerHit.origin = Offset(85f, 33f)
        val start = Offset(270f, 150f)
        state.openCanvasMenu(input, start, slide = true)
        assertTrue(menu.sliding && menu.visible)
        assertEquals(start + state.layerHit.origin, menu.anchor)
        menu.slide(Offset(-96f, 0f), 2f)
        assertEquals(-1, menu.hoverIndex)
        assertNull(menu.endSlide(Offset(-100f, 0f), 2f))
        assertTrue(menu.visible)
        assertFalse(menu.sliding)
        menu.cancelSlide()
        assertTrue(menu.visible)

        state.openCanvasMenu(input, start, slide = true)
        menu.slide(Offset(97f, 0f), 2f)
        assertEquals(1, menu.hoverIndex)
        menu.slide(Offset(-97f, 0f), 2f)
        assertEquals(0, menu.hoverIndex)
        // Android confirms the last highlighted slot even when the up event changes direction.
        assertEquals<CanvasEditAction?>(undo, menu.endSlide(Offset(96f, 0f), 2f))
        assertFalse(menu.visible)
        assertFalse(menu.sliding)
        assertEquals(-1, menu.hoverIndex)
        assertNull(menu.endSlide(Offset(-97f, 0f), 2f))
    }

    @Test fun slidingBackInsideLeavesTheMenuOpenAndCancelOnlyClosesAnActiveSlide() {
        val out = Offset(0f, -80f)
        menu.beginSlide(input, Offset.Zero)
        menu.slide(out, 1f)
        assertEquals(0, menu.hoverIndex)
        menu.slide(Offset.Zero, 1f)
        assertEquals(-1, menu.hoverIndex)
        menu.slide(out, 1f)
        assertNull(menu.endSlide(Offset(0f, -47f), 1f))
        assertTrue(menu.visible && menu.busy)
        assertFalse(menu.sliding)
        queries.single()(true, 7)
        assertEquals(7, menu.capabilities)

        menu.beginSlide(input, Offset.Zero)
        menu.slide(out, 1f)
        menu.cancelSlide()
        queries.last()(true, 7)
        assertFalse(menu.visible)
        assertEquals(-1, menu.hoverIndex)
        assertEquals(0, menu.capabilities)
        assertNull(menu.endSlide(out, 1f))

        menu.beginSlide(input, Offset.Zero)
        menu.slide(out, 1f)
        menu.open(input, null)
        menu.cancelSlide()
        assertTrue(menu.visible)
        assertFalse(menu.sliding)
        assertEquals(-1, menu.hoverIndex)
    }

    @Test fun sixDirectionsUseTheFirstPageEvenWithMoreActionsAndPendingClipboardQueries() {
        val order = QuickAction.DEFAULT_ACTIONS.take(6).map { CanvasEditAction.Shortcut(it) } +
            CanvasEditAction.Clipboard.PASTE
        menu.save(order)
        val directions = listOf(
            Offset(0f, -80f), Offset(80f, -40f), Offset(80f, 40f),
            Offset(0f, 80f), Offset(-80f, 40f), Offset(-80f, -40f),
        )
        for ((index, delta) in directions.withIndex()) {
            menu.beginSlide(input, Offset.Zero)
            assertTrue(menu.busy)
            menu.slide(delta, 1f)
            assertEquals(index, menu.hoverIndex)
            assertEquals(order[index], menu.endSlide(delta, 1f))
            assertFalse(menu.visible)
        }
    }

    @Test fun clipboardSlidesRespectCapabilitiesAtReleaseAndIgnoreLateReplies() {
        val direction = Offset(100f, 50f) // Copy in the three-action default layout.
        fun start() {
            menu.beginSlide(input, Offset.Zero)
            menu.slide(direction, 1f)
            assertEquals(1, menu.hoverIndex)
        }
        start()
        assertNull(menu.endSlide(direction, 1f))
        assertFalse(menu.visible)
        start()
        queries.first()(true, 7)
        assertTrue(menu.busy)
        queries.last()(true, 2)
        assertNull(menu.endSlide(direction, 1f))
        start()
        queries.last()(false, 7)
        assertNull(menu.endSlide(direction, 1f))
        start()
        queries.last()(true, 1)
        assertEquals<CanvasEditAction?>(CanvasEditAction.Clipboard.COPY, menu.endSlide(direction, 1f))
        assertFalse(menu.visible)
    }

    @Test fun invalidSlideInputCannotExecuteOrLeaveAStuckHighlight() {
        menu.save(listOf(CanvasEditAction.Shortcut(QuickAction.UNDO)))
        for (density in listOf(Float.NaN, 0f, -1f, Float.POSITIVE_INFINITY)) {
            menu.beginSlide(input, Offset.Zero)
            menu.slide(Offset(0f, -60f), 1f)
            assertNull(menu.endSlide(Offset(0f, -60f), density))
            assertFalse(menu.visible)
            assertEquals(-1, menu.hoverIndex)
        }
        menu.beginSlide(input, Offset.Zero)
        menu.slide(Offset.Unspecified, 1f)
        assertFalse(menu.sliding)
        assertFalse(menu.visible)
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

    @Test fun alphaLockShortcutTargetsTheHostAndSkipsGeneratorsAndProtectedRows() {
        val base = state.document.layers.single()
        val action = CanvasEditAction.Shortcut(QuickAction.ALPHA_LOCK)
        fun toggle(layer: StudioLayer): List<LayerEdit> {
            state.document = state.document.copy(layers = listOf(layer))
            val edits = mutableListOf<LayerEdit>()
            state.executeCanvasAction(action, { fail("Unexpected $it") }, edits::add)
            return edits
        }
        for (kind in listOf(LayerKind.Fill, LayerKind.PaintedFill)) {
            val layer = base.copy(node = LayerNode(kind, argument = -1))
            assertEquals(listOf<LayerEdit>(LayerEdit.AlphaLock(0, true)), toggle(layer))
            assertEquals(listOf<LayerEdit>(LayerEdit.AlphaLock(0, false)), toggle(layer.copy(alphaLocked = true)))
            assertTrue(toggle(layer.copy(locked = true)).isEmpty())
        }
        assertTrue(toggle(base.copy(node = LayerNode(LayerKind.Pattern, argument = (2 shl 16) or 3))).isEmpty())
        assertTrue(toggle(base.copy(isBackground = true)).isEmpty())
        // The canvas shortcut addresses the host even while its mask is selected.
        val masked = base.copy(node = LayerNode(maskEnabled = true, maskSelected = true))
        assertEquals(listOf<LayerEdit>(LayerEdit.AlphaLock(0, true)), toggle(masked))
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
