// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntOffset
import com.reverie.paint.document.LayerAdjustment
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import com.reverie.paint.model.PenTilt
import kotlin.test.*

class StudioCanvasFilterSceneTest {
    @Test fun previewKeepsTheDragAndEscReturnsTheSameDocumentPointToTheBrush() {
        val state = StudioState().apply {
            val layer = StudioLayer(1L, "Ink", true, false, 255)
            document = StudioDocument(400, 300, listOf(layer), 0, false, false, false)
            sampling.longPressEnabled = false
        }
        val strokes = mutableListOf<Offset>()
        val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                assertEquals(StudioTool.Brush, tool)
                strokes.add(Offset(x, y))
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }
        val requests = mutableListOf<PixelFilterPreview>()
        var image by mutableStateOf<ImageBitmap?>(null)
        var visible by mutableStateOf(false)
        val editor = StudioCanvasFilter(
            state.document, listOf(0), { image }, requests::add, { fail("Unexpected commit") },
            dismiss = { visible = false }, entry = Command.Invert,
        )
        var focused by mutableStateOf(true)
        val window = object : WindowInfo { override val isWindowFocused get() = focused }
        val source = ImageBitmap(400, 300)
        Canvas(source).drawRect(0f, 0f, 400f, 300f, Paint().apply { color = Color.Red })
        val tiles = listOf(DisplayTile(source, IntOffset.Zero, Rect(0f, 0f, 400f, 300f)))
        val scene = ImageComposeScene(800, 600) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    Box(Modifier.fillMaxSize()) {
                        StudioCanvas(state, input, { drawDisplayTiles(tiles, it) }, edit = editor.takeIf { visible })
                        if (visible) CanvasFilterOverlay(state, editor)
                    }
                }
            }
        }
        var time = 0L
        fun render() = repeat(4) {
            Snapshot.sendApplyNotifications()
            time += 16
            scene.render(time * 1_000_000).close()
        }
        fun pointer(type: PointerEventType, point: Offset) {
            scene.sendPointerEvent(
                type, point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = type != Release),
                button = if (type == Move) null else PointerButton.Primary,
            )
            render()
        }
        fun escape() {
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            render()
        }
        try {
            render()
            val viewport = state.viewport
            viewport.mirror()
            viewport.applyGesture(viewport.view.copy(zoom = 1.2f, panX = 29f, panY = 14f, rotation = 37f))
            val before = viewport.view
            val marker = Offset(270f, 110f)
            val screen = viewport.docToScreen(marker)
            fun checkMarker(expected: Color) {
                time += 16
                scene.render(time * 1_000_000).use {
                    val pixels = it.toComposeImageBitmap().toPixelMap()
                    assertEquals(expected, pixels[screen.x.toInt(), screen.y.toInt()])
                }
            }

            // Even at the rotated document perimeter a full-resolution preview must match live sampling.
            fun strip(): IntArray {
                time += 16
                return scene.render(time * 1_000_000).use {
                    IntArray(800 * 400).also { buffer ->
                        it.toComposeImageBitmap().readPixels(buffer, startY = 100, width = 800, height = 400)
                    }
                }
            }
            // Publish the mirror and gesture writes before sampling the rotated live tiles.
            render()
            val baseline = strip()
            visible = true
            render()
            checkMarker(Color.Red)
            image = source
            render()
            assertContentEquals(baseline, strip())
            pointer(Press, Offset(400f, 300f))
            pointer(Move, Offset(320f, 300f))
            assertEquals(LayerAdjustment.Invert.encode(listOf(90)), requests.last().filter.value)
            // A small off-centre mark in a reduced projection detects both orientation and scale errors.
            image = ImageBitmap(40, 30).also {
                Canvas(it).drawRect(25f, 9f, 29f, 13f, Paint().apply { color = Color.Blue })
            }
            render()
            checkMarker(Color.Blue)
            pointer(Move, Offset(240f, 300f))
            pointer(Release, Offset(240f, 300f))
            assertEquals(LayerAdjustment.Invert.encode(listOf(80)), requests.last().filter.value)
            assertTrue(strokes.isEmpty())

            focused = false
            render()
            escape()
            assertTrue(visible)
            focused = true
            render()
            escape()
            assertFalse(visible)
            assertEquals(before, viewport.view)
            assertTrue(viewport.mirrored)
            checkMarker(Color.Red)
            pointer(Press, screen)
            pointer(Release, screen)
            assertTrue((strokes.single() - marker).getDistance() < 1f)
        } finally {
            scene.close()
        }
    }
}
