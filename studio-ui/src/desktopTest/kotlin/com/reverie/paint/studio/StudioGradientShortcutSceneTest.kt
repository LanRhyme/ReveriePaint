// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import com.reverie.paint.model.GradientHandleId
import com.reverie.paint.model.PenTilt
import kotlin.test.*

class StudioGradientShortcutSceneTest {
    private val committed = mutableListOf<Int>()
    private val state = StudioState().apply {
        document = document.copy(width = 800, height = 600)
        tool = StudioTool.RadialGradient
        tool = StudioTool.Brush
        onGradientFinish = { commit ->
            if (commit) committed += gradient.kind
            gradientDraft.clear()
        }
    }
    private val draft = state.gradientDraft
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            assertEquals(StudioTool.LinearGradient, tool)
            draft.begin(Offset(x, y), GradientHandleId.NONE)
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = draft.move(Offset(x, y))
        override fun up() = draft.release(cancel = false)
        override fun cancel() = draft.release(cancel = true)
    }

    private var focused by mutableStateOf(true)
    private val window = object : WindowInfo {
        override val isWindowFocused get() = focused
    }

    private fun withCanvas(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(800, 600, Density(1f)) {
            CompositionLocalProvider(LocalWindowInfo provides window) { StudioCanvas(state, input, {}) }
        }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun shortcut(type: KeyEventType) {
        val key = KeyEvent(Key.G, type, isShiftPressed = true)
        assertTrue(studioKey(state, key, draft.dragging, input::cancel) { fail() })
    }

    private fun ImageComposeScene.pointer(type: PointerEventType) {
        sendPointerEvent(
            type, Offset(if (type == PointerEventType.Press) 150f else 450f, 300f), type = PointerType.Mouse,
            button = if (type == PointerEventType.Move) null else PointerButton.Primary,
            buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
        )
    }

    @Test fun heldLinearShortcutCommitsTheShownShapeBeforeRestoringTheRadialPreference() = withCanvas {
        for (keyFirst in listOf(true, false)) {
            shortcut(KeyEventType.KeyDown)
            pointer(PointerEventType.Press)
            pointer(PointerEventType.Move)
            if (keyFirst) shortcut(KeyEventType.KeyUp)
            assertTrue(draft.dragging)
            pointer(PointerEventType.Release)
            if (!keyFirst) shortcut(KeyEventType.KeyUp)
            assertFalse(draft.active)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(1, state.gradient.kind)
        }
        assertEquals(listOf(0, 0), committed)
    }

    @Test fun focusLossCancelsTheUnfinishedGradientBeforeRestoringTheBrush() = withCanvas {
        shortcut(KeyEventType.KeyDown)
        pointer(PointerEventType.Press)
        pointer(PointerEventType.Move)
        assertTrue(draft.dragging)
        focused = false
        repeat(3) {
            Snapshot.sendApplyNotifications()
            render((it + 1) * 16_000_000L).close()
        }
        assertFalse(draft.active)
        assertFalse(state.keyboard.contact)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(1, state.gradient.kind)
        pointer(PointerEventType.Release)
        assertTrue(committed.isEmpty())
    }
}
