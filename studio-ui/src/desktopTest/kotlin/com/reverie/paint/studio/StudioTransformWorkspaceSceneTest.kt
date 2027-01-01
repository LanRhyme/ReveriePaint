// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.Tabs
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioTransformWorkspaceSceneTest {
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            fail("Transform controls must not paint")
        }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) = Unit
        override fun up() = Unit
        override fun cancel() = Unit
    }

    @Test fun pasteAndTransformRevealTheDockedCanvasUntilApplyOrCancel() {
        val layout = Workspace(Tabs(listOf(DockItem.CANVAS, DockItem.LAYERS), DockItem.LAYERS), locked = true)
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            workspace = layout.focus(DockItem.CANVAS)
            val layer = StudioLayer(1, "Ink", true, false, 255)
            document = StudioDocument(720, 480, listOf(layer), 0, false, false, false)
        }
        var edit by mutableStateOf<StudioCanvasTransform?>(null)
        val previews = mutableListOf<StudioTransform>()
        val applied = mutableListOf<StudioTransform>()
        val previewLabel = runBlocking { getString(Res.string.transform_preview) }
        Panel(1000, 700) {
            StudioTheme(state, painting = true) {
                StudioWorkspace(state, "Page", ColorPainter(Color.Black), input, {}, {}, {}, edit = edit)
            }
        }.use { panel ->
            val viewport = state.viewport
            val width = viewport.width
            val height = viewport.height
            assertTrue(height in 1 until 700)
            viewport.mirror()
            viewport.applyGesture(viewport.view.copy(zoom = 1.3f, panX = 21f, panY = -18f, rotation = 27f))
            val view = viewport.view
            state.workspace = layout
            panel.settleDialog()
            panel.text("Ink")

            fun open(clipboard: Boolean): StudioCanvasTransform {
                previews.clear()
                val editor = StudioCanvasTransform(
                    CanvasArea(240, 160, 120, 80), { null }, previews::add,
                    apply = { applied += it; edit = null }, dismiss = { edit = null }, clipboard = clipboard,
                )
                edit = editor
                panel.settleDialog()
                val bounds = panel.control {
                    it.getOrNull(SemanticsProperties.ContentDescription)?.contains(previewLabel) == true
                }.boundsInRoot
                assertEquals(editor.canvasOrigin, bounds.topLeft)
                assertTrue(bounds.top > 0f)
                assertEquals(width.toFloat(), bounds.width)
                assertEquals(height.toFloat(), bounds.height)
                assertEquals(layout, state.workspace)
                assertEquals(StudioTransform(), previews.last())
                assertTrue(editor.key(state, KeyEvent(Key.DirectionRight, KeyEventType.KeyDown)))
                panel.settleDialog()
                assertEquals(1f, previews.last().tx)
                return editor
            }

            fun checkRestored() {
                panel.settleDialog()
                assertNull(edit)
                panel.text("Ink")
                assertEquals(layout, state.workspace)
                assertEquals(view, viewport.view)
                assertTrue(viewport.mirrored)
                assertEquals(width, viewport.width)
                assertEquals(height, viewport.height)
            }

            fun checkFlipMenu(editor: StudioCanvasTransform) {
                val before = editor.draft.value
                val commits = applied.size
                panel.click(Res.string.transform_flip)
                panel.settleDialog()
                assertTrue(state.toolPopupOpen)
                val keys = listOf(Key.DirectionLeft, Key.Enter, Key.NumPadEnter, Key.Delete, Key.Backspace, Key.Escape)
                for (key in keys) {
                    assertFalse(editor.key(state, KeyEvent(key, KeyEventType.KeyDown)), key.toString())
                }
                assertFalse(editor.key(state, KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
                assertSame(editor, edit)
                assertEquals(before, editor.draft.value)
                assertEquals(commits, applied.size)
                panel.click(8f, 8f)
                panel.settleDialog()
                assertFalse(state.toolPopupOpen)
            }

            checkFlipMenu(open(clipboard = true))
            panel.click(Res.string.common_done)
            checkRestored()
            assertEquals(1f, applied.single().tx)
            val transform = open(clipboard = false)
            checkFlipMenu(transform)
            assertTrue(transform.key(state, KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            checkRestored()
            assertEquals(1, applied.size)
        }
    }
}
