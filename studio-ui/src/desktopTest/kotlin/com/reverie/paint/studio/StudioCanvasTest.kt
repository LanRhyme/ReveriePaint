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
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.CursorPreferences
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

    @Test fun pickerPositionsItsCrosshairAndSamplesTheSameDocumentPointBeforeAndAfterAStyleChange() {
        state.tool = StudioTool.Picker
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, {})
        }.withScene { scene ->
            scene.render(0L).close()
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            fun click(button: PointerButton = PointerButton.Primary) {
                val primary = button == PointerButton.Primary
                scene.sendPointerEvent(
                    PointerEventType.Press, Offset(450f, 414f), type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = primary, isSecondaryPressed = !primary),
                    button = button,
                )
                scene.sendPointerEvent(
                    PointerEventType.Release, Offset(450f, 414f), type = PointerType.Mouse,
                    buttons = PointerButtons(), button = button,
                )
            }
            click()
            assertEquals(Offset(450f, 350f), state.sampling.samplePoint)
            assertEquals(Offset(512f, 320f), points.last())
            state.sampling.loupe = com.reverie.paint.model.EyedropperLoupeStyle.CLASSIC
            click()
            assertEquals(Offset(450f, 366f), state.sampling.samplePoint)
            click(PointerButton.Secondary)
            assertEquals(Offset(450f, 414f), state.sampling.samplePoint)
        }
    }

    @Test fun hoverDotRespondsToBrushAndEraserModesWithoutMovingThePointer() {
        state.tool = StudioTool.Brush
        state.appearance.cursor = CursorPreferences(brushMode = 2, eraserMode = 0, style = 2)
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            scene.sendPointerEvent(PointerEventType.Move, Offset(450f, 350f), type = PointerType.Mouse)
            fun dotShown(time: Long): Boolean {
                Snapshot.sendApplyNotifications()
                return scene.render(time).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    (446..454).any { x -> (346..354).any { y -> pixels[x, y] != Color.White } }
                }
            }
            assertTrue(dotShown(16_000_000L))
            state.tool = StudioTool.Eraser
            assertFalse(dotShown(32_000_000L))
            state.appearance.cursor = state.appearance.cursor.copy(eraserMode = 3)
            assertTrue(dotShown(48_000_000L))
            state.appearance.cursor = state.appearance.cursor.copy(style = 4)
            assertFalse(dotShown(64_000_000L))
        }
    }

    @Test fun horizontalToleranceChangesReachMoveBeforeReleaseAndRestoreBeforeCancellation() {
        state.tool = StudioTool.MagicWand
        val previews = mutableListOf<Int>()
        val applied = mutableListOf<Int>()
        val cancelled = mutableListOf<Int>()
        val adapter = object : CanvasInput by input {
            override fun move(x: Float, y: Float, pressure: Float, time: Long) {
                previews += state.selectionOptions.tolerance
            }
            override fun up() { applied += state.selectionOptions.tolerance }
            override fun cancel() { cancelled += state.selectionOptions.tolerance }
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, adapter, {})
        }.withScene { scene ->
            scene.render(0).close()
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            fun send(type: PointerEventType, x: Int) {
                scene.sendPointerEvent(
                    type, Offset(x.toFloat(), 350f), type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
            }
            send(PointerEventType.Press, 450)
            send(PointerEventType.Move, 460)
            assertFalse(state.toleranceDrag.visible)
            send(PointerEventType.Move, 465)
            assertTrue(state.toleranceDrag.visible)
            send(PointerEventType.Move, 490)
            send(PointerEventType.Release, 495)
            assertEquals(listOf(24, 24, 34, 36), previews)
            assertEquals(listOf(36), applied)
            assertFalse(state.toleranceDrag.visible)
            state.tool = StudioTool.SelectSimilar
            send(PointerEventType.Press, 450)
            send(PointerEventType.Move, 435)
            send(PointerEventType.Move, 410)
            assertEquals(26, previews.last())
            state.busy = true
            send(PointerEventType.Move, 400)
            assertFalse(state.toleranceDrag.visible)
            assertEquals(36, cancelled.last())
            send(PointerEventType.Release, 400)
            assertEquals(1, applied.size)
        }
    }

    @Test fun selectionStripesStayOutsideSelectionAndFollowOpacityOnlyDuringSelection() {
        state.tool = StudioTool.Select
        state.appearance.speed = UiAnimationSpeed.OFF
        state.selectionPreview = CanvasArea(464, 288, 96, 64)
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            fun outside(time: Long): Float {
                Snapshot.sendApplyNotifications()
                return scene.render(time).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    assertEquals(Color.White, pixels[450, 350])
                    pixels[300, 350].red
                }
            }
            val shaded = outside(16_000_000L)
            assertTrue(shaded < 1f)
            state.appearance.selectionMaskOpacity = .1f
            assertTrue(outside(32_000_000L) > shaded)
            state.viewport.mirror()
            state.viewport.rotate(clockwise = true)
            assertTrue(outside(48_000_000L) < 1f)
            state.tool = StudioTool.Brush
            assertEquals(1f, outside(64_000_000L))
        }
    }

    @Test fun uncommittedPolygonShadesOutsideItsClosedContourAndUndoRemovesShading() {
        state.appearance.speed = UiAnimationSpeed.OFF
        state.tool = StudioTool.Lasso
        state.lasso.mode = LassoSubMode.POLYLINE
        val reject: (IntArray, StudioDocument) -> Unit = { _, _ -> fail("Unexpected commit") }
        for (vertex in listOf(Offset(432f, 240f), Offset(592f, 240f), Offset(432f, 400f))) {
            state.lasso.start(state.document, vertex, 0L, 1f, reject)
            state.lasso.release(state.document, reject)
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.reset(actual = true)
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).use { frame ->
                val pixels = frame.toComposeImageBitmap().toPixelMap()
                assertEquals(Color.White, pixels[420, 320])
                assertTrue(pixels[490, 416].red < 1f)
            }
            state.lasso.undo()
            Snapshot.sendApplyNotifications()
            scene.render(32_000_000L).use { frame ->
                assertEquals(Color.White, frame.toComposeImageBitmap().toPixelMap()[490, 416])
            }
            assertNull(state.document.selection)
        }
    }

    @Test fun lassoAndEllipseMaskFollowTheOutlineRatherThanTheBoundingBox() {
        state.appearance.speed = UiAnimationSpeed.OFF
        state.tool = StudioTool.SelectEllipse
        val area = CanvasArea(432, 240, 160, 160, SelectionShape.Ellipse)
        state.selectionPreview = area
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.reset(actual = true)
            fun verify(time: Long, selectedX: Int, gapX: Int) {
                Snapshot.sendApplyNotifications()
                scene.render(time).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    assertEquals(Color.White, pixels[selectedX, 320])
                    assertTrue(pixels[gapX, 416].red < 1f)
                }
            }
            verify(16_000_000L, 450, 516)
            state.tool = StudioTool.Lasso
            val triangle = SelectionShape.Lasso(listOf(0, 0, 160, 0, 0, 160))
            state.selectionPreview = area.copy(shape = triangle)
            verify(32_000_000L, 420, 490)
            state.viewport.mirror()
            verify(48_000_000L, 480, 410)
            state.viewport.mirror()
            val rings = SelectionShape.Compound(listOf(
                0, 0, 160, 0, 160, 160, 0, 160, -1, -1,
                40, 40, 120, 40, 120, 120, 40, 120,
            ))
            state.selectionPreview = area.copy(shape = rings)
            Snapshot.sendApplyNotifications()
            scene.render(64_000_000L).use { frame ->
                val pixels = frame.toComposeImageBitmap().toPixelMap()
                assertTrue(pixels[450, 350].red < 1f)
                assertEquals(Color.White, pixels[390, 350])
                assertTrue(pixels[300, 350].red < 1f)
            }
        }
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
