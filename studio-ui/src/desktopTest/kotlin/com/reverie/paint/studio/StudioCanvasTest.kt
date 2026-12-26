// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import kotlin.test.*

class StudioCanvasTest {
    private inline fun ImageComposeScene.withScene(block: (ImageComposeScene) -> Unit) {
        try { block(this) } finally { close() }
    }

    private val state = StudioState().apply {
        document = StudioDocument(1024, 640, emptyList(), -1, false, false, false)
    }
    private val points = mutableListOf<Offset>()
    private var ended = false
    private val input = object : CanvasInput {
        override fun down(x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long, density: Float) {
            points.add(Offset(x, y))
        }

        override fun move(x: Float, y: Float, pressure: Float, time: Long) {
            points.add(Offset(x, y))
        }

        override fun up() { ended = true }
        override fun cancel() = Unit
    }

    private val tiles = List(2) { i ->
        val bitmap = ImageBitmap(513, 640)
        val paint = Paint().apply { color = Color.White }
        Canvas(bitmap).drawRect(0f, 0f, 513f, 640f, paint)
        DisplayTile(bitmap, IntOffset(i * 511, 0), Rect(i * 512f, 0f, (i + 1) * 512f, 640f))
    }

    @Test fun fractionalScaleAndRotationHaveNoCheckerSeams() {
        ImageComposeScene(893, 697, Density(1.25f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.pan(.37f, .52f)
            repeat(3) { step ->
                if (step > 0) state.viewport.rotate(clockwise = true)
                Snapshot.sendApplyNotifications()
                scene.render(16_000_000L * (step + 1)).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    for (x in 325..575) for (y in 205..495) {
                        if (pixels[x, y] != Color.White) fail("Unexpected seam at $x, $y for step $step")
                    }
                }
            }
        }
    }

    @Test fun mouseUsesInverseViewportAndForwardsReleasePositionEvenWithoutAMoveEvent() {
        ImageComposeScene(900, 700, Density(1.5f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.apply {
                pan(33f, 24f)
                rotate(clockwise = true)
                mirror()
                zoom(true, 380f, 200f)
            }
            val first = Offset(430f, 230f)
            val last = Offset(470f, 250f)
            scene.sendPointerEvent(
                PointerEventType.Press, first, type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true),
                button = PointerButton.Primary,
            )
            scene.sendPointerEvent(
                PointerEventType.Release, last, type = PointerType.Mouse,
                buttons = PointerButtons(), button = PointerButton.Primary,
            )
            assertTrue(ended)
            assertEquals(2, points.size)
            val expected = FloatArray(2)
            listOf(first, last).forEachIndexed { i, screen ->
                state.viewport.screenToDoc(screen.x, screen.y, expected)
                assertEquals(Offset(expected[0], expected[1]), points[i])
            }
        }
    }
}
