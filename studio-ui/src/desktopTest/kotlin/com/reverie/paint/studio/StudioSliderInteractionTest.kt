// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PresetSlider
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class StudioSliderInteractionTest {
    @Test fun trackClickOpensWithoutPaintingAndEscapeDismissesThePopup() {
        val state = StudioState().apply {
            brushFlow = .37f
            document = document.copy(width = 640, height = 480)
        }
        val scene = ImageComposeScene(640, 480) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioQuickSlider(state, PresetSlider.FLOW, Modifier.size(180.dp, 32.dp), Orientation.Horizontal)
            }
        }
        var time = 0L
        fun render() = repeat(6) {
            time += 16_000_000L
            Snapshot.sendApplyNotifications()
            scene.render(time).close()
        }
        fun tap() {
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, Offset(24f, 16f), type = PointerType.Mouse, button = PointerButton.Primary,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                )
            }
            render()
        }
        fun slotsVisible(): Boolean {
            fun found(node: SemanticsNode): Boolean =
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "75%" } == true ||
                    node.children.any(::found)
            return scene.semanticsOwners.any { found(it.rootSemanticsNode) }
        }
        try {
            render()
            assertFalse(slotsVisible())
            tap()
            assertEquals(.37f, state.brushFlow)
            assertFalse(state.toolPreview.visible)
            assertTrue(slotsVisible())
            assertTrue(state.editingText)
            val four = KeyEvent(Key.Four, KeyEventType.KeyDown)
            assertFalse(studioKey(state, four, drawing = false, cancel = {}) { fail("Canvas handled keypad: $it") })
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            render()
            assertFalse(slotsVisible())
            assertFalse(state.editingText)
            var executed: Command? = null
            assertTrue(studioKey(state, four, drawing = false, cancel = {}) { executed = it })
            assertEquals(Command.RotateLeft, executed)
            studioKey(state, KeyEvent(Key.Four, KeyEventType.KeyUp), drawing = false, cancel = {}) {}
            tap()
            assertTrue(slotsVisible())
            state.tool = StudioTool.Eraser
            render()
            assertFalse(slotsVisible())
            assertFalse(state.editingText)
            assertEquals(1f, state.brushFlow)
            state.tool = StudioTool.Brush
            assertEquals(.37f, state.brushFlow)
        } finally {
            scene.close()
        }
    }
}
