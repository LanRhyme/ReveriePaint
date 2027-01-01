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
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class StudioLayerHitInputTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false)
        shortcuts = shortcuts.assign(Command.PickLayer, 0, "F4", transfer = true)
    }
    private val hits = mutableListOf<Pair<Offset, Offset>>()
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) =
            fail("Picking must not draw or sample")
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = fail("Uncaptured move")
        override fun up() = fail("Uncaptured release")
        override fun cancel() = Unit
        override fun selectLayerAtPoint(anchor: Offset, x: Float, y: Float) {
            hits += anchor to Offset(x, y)
        }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, {}, Modifier.padding(start = 100.dp, top = 100.dp))
        }
        try {
            scene.render(0L).close()
            state.viewport.actualSize()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.mouse(type: PointerEventType, x: Float, y: Float, held: Boolean = false) {
        sendPointerEvent(
            type, Offset(x, y), type = PointerType.Mouse,
            button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            buttons = PointerButtons(isPrimaryPressed = held || type == PointerEventType.Press),
        )
    }

    private fun key(key: Key = Key.F4) {
        fun send(type: KeyEventType) = studioKey(state, KeyEvent(key, type), false, { fail() }) {
            assertEquals(Command.PickLayer, it)
            state.pickLayerFromShortcut(input)
        }
        assertTrue(send(KeyEventType.KeyDown))
        send(KeyEventType.KeyUp)
    }

    @Test fun shortcutUsesHoveredDocumentPointWithSeparateWindowAnchor() = scene {
        state.viewport.mirror()
        state.viewport.rotateQuarter(true)
        state.viewport.pan(25f, -10f)
        mouse(PointerEventType.Move, 575f, 470f)
        key()
        val (anchor, doc) = hits.single()
        assertEquals(Offset(575f, 470f), anchor)
        assertEquals(320f, doc.x, .001f)
        assertEquals(250f, doc.y, .001f)
    }

    @Test fun noHoverArmsExactlyOneClickAndEscapeDisarmsIt() = scene {
        key()
        assertTrue(state.layerHit.waiting)
        assertEquals(Res.string.shortcut_pick_hint, state.actions.message)
        key(Key.Escape)
        assertFalse(state.layerHit.waiting)
        assertNull(state.actions.message)
        key()
        mouse(PointerEventType.Press, 500f, 400f)
        mouse(PointerEventType.Move, 510f, 410f, held = true)
        mouse(PointerEventType.Release, 510f, 410f)
        assertFalse(state.layerHit.waiting)
        assertFalse(state.keyboard.contact)
        assertEquals(Offset(500f, 400f) to Offset(400f, 300f), hits.single())
    }

    @Test fun longPressUsesTheOriginalPointAndConsumesTheWholeDrag() = scene {
        state.sampling.longPressAction = CanvasLongPress.SelectLayer
        state.sampling.sensitivity = 5
        mouse(PointerEventType.Press, 400f, 320f)
        val start = System.nanoTime()
        while (hits.isEmpty() && System.nanoTime() - start < 3_000_000_000L) {
            Thread.sleep(15)
            render(System.nanoTime() - start).close()
        }
        mouse(PointerEventType.Move, 490f, 430f, held = true)
        mouse(PointerEventType.Release, 490f, 430f)
        assertEquals(Offset(400f, 320f) to Offset(300f, 220f), hits.single())
        assertFalse(state.keyboard.contact)
    }

    @Test fun changingDocumentAndClickingAgainBothInvalidateInFlightLookups() = scene {
        val first = state.layerHit.begin()
        state.document = state.document.copy(active = -1)
        assertFalse(state.layerHit.complete(first, Offset.Zero, listOf(0)))
        val next = state.layerHit.begin()
        mouse(PointerEventType.Press, 400f, 320f)
        assertFalse(state.layerHit.complete(next, Offset.Zero, listOf(0)))
        assertFalse(state.layerHit.visible)
        state.keyboard.cancel()
    }
}
