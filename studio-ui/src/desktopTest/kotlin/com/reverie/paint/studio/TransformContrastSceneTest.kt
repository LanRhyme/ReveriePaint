// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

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
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.TransformMode
import kotlin.test.*
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

class TransformContrastSceneTest {
    private class Editor : AutoCloseable {
        val state = StudioState().apply {
            val layer = StudioLayer(1L, "Sample", true, false, 255)
            document = StudioDocument(640, 400, listOf(layer), 0, false, false, false)
            viewport.resize(1000, 720, 640, 400)
            viewport.actualSize()
            appearance.canvasDisplay = appearance.canvasDisplay.copy(grid = false)
            appearance.canvasBackground = Color.White
        }

        private val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                fail("Unexpected brush stroke")
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) = Unit
            override fun up() = Unit
            override fun cancel() = Unit
        }

        // The last band stays transparent, so its contrast depends on the composited canvas backdrop.
        fun bands(reverse: Boolean = false): ImageBitmap {
            val image = ImageBitmap(640, 400)
            val canvas = Canvas(image)
            val colors = listOf(Color.Black, Color.White, Color.Red, Color.Green)
            for (i in colors.indices) {
                val paint = Paint().apply { color = colors[if (reverse) 3 - i else i] }
                canvas.drawRect(112f * i, 0f, 112f * (i + 1), 400f, paint)
            }
            return image
        }

        var preview by mutableStateOf<ImageBitmap?>(null)
        val editor = StudioCanvasTransform(CanvasArea(32, 80, 576, 224), { preview }, {}, {}, {})
        private val tiles = listOf(DisplayTile(bands(), IntOffset.Zero, Rect(0f, 0f, 640f, 400f)))
        private val window = object : WindowInfo { override val isWindowFocused = true }
        private var ms = 0L
        private val scene = ImageComposeScene(1000, 720, Density(2f)) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(dark = false)) {
                    Box(Modifier.fillMaxSize()) {
                        StudioCanvas(state, input, { drawDisplayTiles(tiles, it) }, edit = editor)
                        CanvasTransformOverlay(state, editor)
                    }
                }
            }
        }

        fun pixels(): PixelMap {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                ms += 16
                scene.render(ms * 1_000_000).close()
            }
            ms += 16
            return scene.render(ms * 1_000_000).use { it.toComposeImageBitmap().toPixelMap() }
        }

        fun pressTop(press: Boolean) {
            scene.sendPointerEvent(
                if (press) PointerEventType.Press else PointerEventType.Release,
                state.viewport.docToScreen(Offset(160f, 80f)), type = PointerType.Mouse, timeMillis = ms,
                buttons = PointerButtons(isPrimaryPressed = press), button = PointerButton.Primary,
            )
        }

        override fun close() = scene.close()
    }

    // Sample a neighborhood around the projected edge to allow for subpixel coverage after rotation.
    private fun Editor.checkEdge(pixels: PixelMap, x: Float, y: Float, white: Boolean) {
        val p = state.viewport.docToScreen(Offset(x, y))
        val near = (-1..1).flatMap { dx ->
            (-1..1).map { dy -> pixels[p.x.toInt() + dx, p.y.toInt() + dy] }
        }
        val found = near.any {
            if (white) minOf(it.red, it.green, it.blue) > .84f else maxOf(it.red, it.green, it.blue) < .16f
        }
        assertTrue(found, "Expected white=$white at ($x, $y), projected to $p: $near")
    }

    @Test fun oneEdgeFollowsTileColorsTransparentBackdropAndReplacementPreviews() = Editor().use { ui ->
        val xs = listOf(76f, 166f, 270f, 390f, 520f)
        val initial = ui.pixels()
        for ((i, x) in xs.withIndex()) ui.checkEdge(initial, x, 80f, white = i == 0 || i == 2)
        ui.editor.draft.nudge(0f, 8f)
        ui.preview = ui.bands(reverse = true)
        val reversed = ui.pixels()
        for ((i, x) in xs.withIndex()) ui.checkEdge(reversed, x, 88f, white = i == 1 || i == 3)

        // Keep all handles fixed. Publishing a different image must invalidate the outline independently.
        ui.preview = ui.bands()
        val restored = ui.pixels()
        for ((i, x) in xs.withIndex()) ui.checkEdge(restored, x, 88f, white = i == 0 || i == 2)
        ui.state.appearance.canvasBackground = Color.Black
        ui.checkEdge(ui.pixels(), 520f, 88f, white = true)
    }

    @Test fun onlyTheHeldEdgeDoublesItsScreenSpaceWidth() = Editor().use { ui ->
        // Sum the white coverage over black at 2x density so antialiasing can straddle adjacent rows.
        fun width(pixels: PixelMap, y: Float): Float {
            val p = ui.state.viewport.docToScreen(Offset(76f, y))
            var coverage = 0f
            for (dy in -5..5) coverage += pixels[p.x.toInt(), p.y.toInt() + dy].red
            return coverage
        }
        assertEquals(2f, width(ui.pixels(), 80f), .55f)
        ui.pressTop(true)
        val active = ui.pixels()
        assertEquals(4f, width(active, 80f), .55f)
        assertEquals(2f, width(active, 304f), .55f)
        ui.pressTop(false)
        ui.state.viewport.zoom(true)
        assertEquals(2f, width(ui.pixels(), 80f), .55f)
    }

    @Test fun slopedPerspectiveEdgeTracksTheRotatedMirroredCanvas() = Editor().use { ui ->
        ui.pixels()
        val draft = ui.editor.draft
        draft.selectMode(TransformMode.PERSPECTIVE, ui.editor.source)
        val quad = StudioQuad(Offset(32f, 72f), Offset(608f, 144f), Offset(608f, 304f), Offset(32f, 304f))
        draft.update(draft.value.copy(quad = quad))
        ui.preview = ui.bands()
        val viewport = ui.state.viewport
        viewport.mirror()
        viewport.applyGesture(viewport.view.copy(rotation = 18f))
        val picture = ui.pixels()
        for (x in listOf(76f, 166f, 270f, 390f, 520f)) {
            ui.checkEdge(picture, x, 72f + (x - 32f) / 8f, white = x == 76f || x == 270f)
        }
    }
}
