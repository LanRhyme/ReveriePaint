// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.CompositionGuide
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.CursorPreferences
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.test.*

class StudioCanvasTest {
    private inline fun ImageComposeScene.withScene(block: (ImageComposeScene) -> Unit) {
        try { block(this) } finally { close() }
    }

    private fun ImageComposeScene.pixelSampler(): () -> PixelMap {
        var time = 0L
        return {
            Snapshot.sendApplyNotifications()
            render(time++ * 16_000_000L).close()
            Snapshot.sendApplyNotifications()
            render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
        }
    }

    private fun PixelMap.gridVisible() = (318..482).any { x -> (256..304).any { y ->
        this[x, y].red in .05f..0.35f
    } }

    private val state = StudioState().apply {
        document = StudioDocument(1024, 640, emptyList(), -1, false, false, false)
    }
    private val points = mutableListOf<Offset>()
    private var ended = false
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            points.add(Offset(x, y))
        }

        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) {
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

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun zoomShortcut(key: Key) {
        fun send(type: KeyEventType) = studioKey(
            state, KeyEvent(key, type, isCtrlPressed = true), drawing = false, cancel = { fail() },
        ) {
            assertEquals(if (key == Key.Equals) Command.ZoomIn else Command.ZoomOut, it)
            state.zoomFromShortcut(it == Command.ZoomIn)
        }
        assertTrue(send(KeyEventType.KeyDown))
        send(KeyEventType.KeyUp)
    }

    private fun checkKeyboardZoom(key: Key, pivot: Offset, zoom: Float) {
        val view = state.viewport
        val before = FloatArray(2)
        val after = FloatArray(2)
        view.screenToDoc(pivot.x, pivot.y, before)
        zoomShortcut(key)
        assertEquals(zoom, view.view.zoom, .00001f)
        view.screenToDoc(pivot.x, pivot.y, after)
        assertEquals(before[0], after[0], .002f)
        assertEquals(before[1], after[1], .002f)
    }

    @Test fun keyboardZoomFollowsMouseHoverAndReturnsToTheViewCenterOnExit() {
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            Snapshot.sendApplyNotifications()
            scene.render(8_000_000L).close()
            val view = state.viewport
            view.rotate(true)
            view.mirror()
            view.pan(34f, -52f)
            val hover = Offset(330f, 233f)
            scene.sendPointerEvent(PointerEventType.Move, hover, type = PointerType.Mouse)
            checkKeyboardZoom(Key.Equals, hover, 1.2f)
            scene.sendPointerEvent(PointerEventType.Exit, hover, type = PointerType.Mouse)
            checkKeyboardZoom(Key.Minus, Offset(450f, 350f), 1f)
            val next = Offset(572f, 407f)
            scene.sendPointerEvent(PointerEventType.Move, next, type = PointerType.Mouse)
            checkKeyboardZoom(Key.Equals, next, 1.2f)
            assertTrue(points.isEmpty())
        }
    }

    @Test fun keyboardZoomCannotInterruptMiddleButtonPanAndWorksAgainAfterRelease() {
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            val start = Offset(330f, 233f)
            val end = start + Offset(43f, 18f)
            val pressed = PointerButtons(isTertiaryPressed = true)
            scene.sendPointerEvent(
                PointerEventType.Press, start, type = PointerType.Mouse,
                button = PointerButton.Tertiary, buttons = pressed,
            )
            assertTrue(state.keyboard.contact)
            val before = state.viewport.view
            zoomShortcut(Key.Equals)
            assertEquals(before, state.viewport.view)
            scene.sendPointerEvent(PointerEventType.Move, end, type = PointerType.Mouse, buttons = pressed)
            scene.sendPointerEvent(
                PointerEventType.Release, end, type = PointerType.Mouse,
                button = PointerButton.Tertiary, buttons = PointerButtons(),
            )
            assertFalse(state.keyboard.contact)
            assertEquals(before.panX + 43f, state.viewport.view.panX)
            assertEquals(before.panY + 18f, state.viewport.view.panY)
            checkKeyboardZoom(Key.Equals, end, 1.2f)
            assertTrue(points.isEmpty())
        }
    }

    @Test fun zoomToolAndTemporaryZoomKeepThePivotAndNeverStartInk() {
        state.tool = StudioTool.Zoom
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            val view = state.viewport
            val pivot = Offset(330f, 233f)
            var time = 0L
            fun pointer(event: PointerEventType, dx: Float = 0f, ctrl: Boolean = false) {
                time += 20
                scene.sendPointerEvent(
                    event, pivot + Offset(dx, 0f), timeMillis = time, type = PointerType.Mouse,
                    button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                    buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
                    keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl),
                )
            }
            view.rotate(true)
            view.mirror()
            view.pan(34f, -52f)
            val origin = FloatArray(2)
            view.screenToDoc(pivot.x, pivot.y, origin)
            fun assertPivot() {
                val point = FloatArray(2)
                view.screenToDoc(pivot.x, pivot.y, point)
                assertEquals(origin[0], point[0], .002f)
                assertEquals(origin[1], point[1], .002f)
            }
            pointer(PointerEventType.Press)
            pointer(PointerEventType.Release)
            assertEquals(1.25f, view.view.zoom)
            assertPivot()
            pointer(PointerEventType.Press)
            pointer(PointerEventType.Move, 308f)
            assertEquals(1.25f * kotlin.math.exp(1f), view.view.zoom, .00001f)
            assertPivot()
            pointer(PointerEventType.Move, -308f)
            pointer(PointerEventType.Release, -308f)
            assertEquals(1.25f * kotlin.math.exp(-1f), view.view.zoom, .00001f)
            assertPivot()
            val before = view.view
            view.locked = true
            pointer(PointerEventType.Press)
            pointer(PointerEventType.Release)
            view.locked = false
            pointer(PointerEventType.Press)
            assertTrue(state.cancelShortcutDrag())
            pointer(PointerEventType.Release)
            pointer(PointerEventType.Press)
            state.cancelShortcutInput()
            pointer(PointerEventType.Release)
            assertEquals(before, view.view)
            pointer(PointerEventType.Press)
            view.reset()
            pointer(PointerEventType.Move, 280f)
            pointer(PointerEventType.Release, 280f)
            assertEquals(1f, view.view.zoom)
            state.tool = StudioTool.Brush
            @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
            fun space(type: KeyEventType) = studioKey(
                state, KeyEvent(Key.Spacebar, type, isCtrlPressed = true), false, { fail() }, { fail() },
            )
            assertTrue(space(KeyEventType.KeyDown))
            pointer(PointerEventType.Press, ctrl = true)
            assertTrue(space(KeyEventType.KeyUp))
            pointer(PointerEventType.Release)
            assertEquals(1.25f, view.view.zoom)
            assertEquals(StudioTool.Brush, state.tool)
            assertTrue(points.isEmpty())
            assertFalse(ended)
            pointer(PointerEventType.Press)
            pointer(PointerEventType.Release)
            assertTrue(points.isNotEmpty())
            assertTrue(ended)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun secondTouchCancelsZoomUntilANewPress() {
        state.tool = StudioTool.Zoom
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            fun finger(id: Long, down: Boolean) = ComposeScenePointer(
                PointerId(id), Offset(300f + id * 50f, 350f), down, PointerType.Touch,
            )
            scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, true)), timeMillis = 10L)
            assertTrue(state.keyboard.zooming)
            scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, true), finger(2, true)), timeMillis = 20L)
            assertFalse(state.keyboard.contact)
            scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, true), finger(2, false)), timeMillis = 30L)
            scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, false)), timeMillis = 40L)
            assertEquals(1f, state.viewport.view.zoom)
            scene.sendPointerEvent(PointerEventType.Press, listOf(finger(3, true)), timeMillis = 50L)
            scene.sendPointerEvent(PointerEventType.Release, listOf(finger(3, false)), timeMillis = 60L)
            assertEquals(1.25f, state.viewport.view.zoom)
            assertTrue(points.isEmpty())
        }
    }

    private fun ImageComposeScene.primaryMouse(
        event: PointerEventType, dx: Float = 0f, dy: Float = 0f, ctrl: Boolean = false, alt: Boolean = false,
    ) {
        sendPointerEvent(
            event, Offset(450f + dx, 350f + dy), type = PointerType.Mouse,
            button = if (event == PointerEventType.Move) null else PointerButton.Primary,
            buttons = PointerButtons(isPrimaryPressed = event != PointerEventType.Release),
            keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl, isAltPressed = alt),
        )
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun holdingSmudgeKeepsTheActiveStrokeUntilLiftThenRestoresBrush() {
        val tools = mutableListOf<StudioTool>()
        val adapter = object : CanvasInput by input {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                tools += tool
            }
        }
        state.diameter = 29f
        state.smudgeDiameter = 46f
        fun key(type: KeyEventType) = studioKey(state, KeyEvent(Key.S, type), false, { fail() }, { fail() })
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, adapter, {}) }.withScene { scene ->
            scene.render(0L).close()
            assertTrue(key(KeyEventType.KeyDown))
            assertEquals(46f, state.cursorDiameter)
            scene.primaryMouse(PointerEventType.Press)
            assertTrue(state.awaitingPick)
            scene.primaryMouse(PointerEventType.Move, 75f)
            assertEquals(listOf(StudioTool.Smudge), tools)
            assertTrue(key(KeyEventType.KeyUp))
            assertEquals(StudioTool.Smudge, state.tool)
            scene.primaryMouse(PointerEventType.Release, 80f)
            assertTrue(ended)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(29f, state.diameter)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun dragKeysUseTheInitialActionUntilLiftAndPreserveTheSelectedTool() {
        val tools = mutableListOf<StudioTool>()
        val adapter = object : CanvasInput by input {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                tools += tool
            }
        }
        fun send(type: KeyEventType) = studioKey(state, KeyEvent(Key.R, type), false, { fail() }, { fail() })
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, adapter, {}) }.withScene { scene ->
            scene.render(0L).close()
            assertTrue(send(KeyEventType.KeyDown))
            scene.primaryMouse(PointerEventType.Press, 110f)
            assertTrue(send(KeyEventType.KeyUp))
            scene.primaryMouse(PointerEventType.Move, 0f, 110f)
            scene.primaryMouse(PointerEventType.Release, 0f, 110f)
            assertEquals(90f, state.viewport.view.rotation)
            assertTrue(tools.isEmpty())
            state.shortcutDrags = mapOf("brush:R" to DragAction.ERASE, "global:ALT" to DragAction.OFF)
            assertTrue(send(KeyEventType.KeyDown))
            scene.primaryMouse(PointerEventType.Press)
            assertTrue(send(KeyEventType.KeyUp))
            scene.primaryMouse(PointerEventType.Release)
            assertEquals(listOf(StudioTool.Eraser), tools)
            assertEquals(StudioTool.Brush, state.tool)
            scene.primaryMouse(PointerEventType.Press, alt = true)
            scene.primaryMouse(PointerEventType.Release)
            assertEquals(listOf(StudioTool.Eraser, StudioTool.Brush), tools)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun temporaryPaletteRespectsTheFollowAndAutoHidePreferences() {
        fun send(type: KeyEventType) = studioKey(state, KeyEvent(Key.Q, type), false, { fail() }, { fail() })
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            state.keyboard.drag.pointer = Offset(400f, 250f)
            state.quickColorFollowsStylus = false
            assertTrue(send(KeyEventType.KeyDown))
            assertNull(assertNotNull(state.windows.temporaryColor).xPx)
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Release)
            assertNotNull(state.windows.temporaryColor)
            assertTrue(send(KeyEventType.KeyUp))
            assertNull(state.windows.temporaryColor)
            state.quickColorFollowsStylus = true
            state.quickColorAutoHideOnStroke = true
            assertTrue(send(KeyEventType.KeyDown))
            assertEquals(450f, assertNotNull(state.windows.temporaryColor).xPx)
            scene.primaryMouse(PointerEventType.Press)
            assertNull(state.windows.temporaryColor)
            scene.primaryMouse(PointerEventType.Release)
            assertNull(state.windows.temporaryColor)
            assertTrue(send(KeyEventType.KeyUp))
            val panel = com.reverie.paint.model.workspace.DockItem.QUICK_COLOR
            state.showPanel(panel)
            assertTrue(send(KeyEventType.KeyDown))
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Release)
            assertTrue(send(KeyEventType.KeyUp))
            assertTrue(state.panelVisible(panel))
        }
    }

    @Test fun ctrlAltDragScalesTheOriginalDiameterInDpUntilReleaseWithoutEditingTheDocument() {
        state.diameter = 24f
        val document = state.document
        ImageComposeScene(900, 700, Density(2f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.zoom(true)
            val view = state.viewport.view
            scene.primaryMouse(PointerEventType.Press, ctrl = true, alt = true)
            assertTrue(state.keyboard.contact)
            assertFalse(state.awaitingPick)
            scene.primaryMouse(PointerEventType.Move, 240f, 80f, ctrl = true, alt = true)
            assertEquals(24f * kotlin.math.exp(1f), state.diameter, .001f)
            assertTrue(state.toolPreview.visible && state.toolPreview.size)
            // The gesture belongs to the initial chord, even after Ctrl and then Alt are released.
            scene.primaryMouse(PointerEventType.Move, 0f, -90f, alt = true)
            assertEquals(24f, state.diameter, .001f)
            scene.primaryMouse(PointerEventType.Move, -240f)
            val finalSize = 24f * kotlin.math.exp(-1f)
            assertEquals(finalSize, state.diameter, .001f)
            scene.primaryMouse(PointerEventType.Release, -240f)
            assertEquals(finalSize, state.diameter, .001f)
            assertFalse(state.keyboard.contact)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(view, state.viewport.view)
            assertSame(document, state.document)
            assertFalse(state.document.canUndo)
            assertTrue(points.isEmpty())
            assertFalse(ended)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun cancellingCtrlAltResizeRestoresDiameterAndLeavesAltPickerAndNextStrokeAvailable() {
        state.diameter = 32f
        state.sampling.longPressEnabled = false
        val tools = mutableListOf<StudioTool>()
        val adapter = object : CanvasInput by input {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                tools += tool
                input.down(x, y, pressure, tool, time, density, isStylus, tilt)
            }
        }
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, adapter, {}) }.withScene { scene ->
            scene.render(0L).close()
            for (escape in listOf(true, false)) {
                scene.primaryMouse(PointerEventType.Press, ctrl = true, alt = true)
                scene.primaryMouse(PointerEventType.Move, 120f, ctrl = true, alt = true)
                assertEquals(32f * kotlin.math.exp(1f), state.diameter, .001f)
                if (escape) {
                    val key = KeyEvent(Key.Escape, KeyEventType.KeyDown, isCtrlPressed = true, isAltPressed = true)
                    assertTrue(studioKey(state, key, drawing = false, cancel = { fail() }) { fail() })
                } else state.cancelShortcutInput()
                assertEquals(32f, state.diameter)
                assertFalse(state.keyboard.contact)
                assertFalse(state.toolPreview.visible)
                scene.primaryMouse(PointerEventType.Move, -120f, ctrl = true, alt = true)
                scene.primaryMouse(PointerEventType.Release, -120f)
                assertEquals(32f, state.diameter)
                assertTrue(points.isEmpty())
                assertFalse(ended)
            }

            scene.primaryMouse(PointerEventType.Press, alt = true)
            assertEquals(listOf(StudioTool.Picker), tools)
            assertEquals(Offset(450f, 350f), state.sampling.samplePoint)
            scene.primaryMouse(PointerEventType.Release, alt = true)
            assertTrue(ended)
            ended = false
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Release)
            assertEquals(listOf(StudioTool.Picker, StudioTool.Brush), tools)
            assertTrue(ended)
            assertEquals(32f, state.diameter)
        }
    }

    @Test fun scrollAndMiddleDragKeepTheirPivotsWithoutCapturingInkOrPickers() {
        val pressed = mutableListOf<StudioTool>()
        val adapter = object : CanvasInput by input {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                pressed += tool
                input.down(x, y, pressure, tool, time, density, isStylus, tilt)
            }
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, adapter, {})
        }.withScene { scene ->
            scene.render(0L).close()
            val view = state.viewport
            val pivot = Offset(301f, 233f)
            fun pointer(
                event: PointerEventType, point: Offset = pivot, button: PointerButton = PointerButton.Tertiary,
                shift: Boolean = true, alt: Boolean = false, delta: Float = 0f,
            ) {
                val down = event != PointerEventType.Release &&
                    (event != PointerEventType.Scroll || button == PointerButton.Primary)
                scene.sendPointerEvent(
                    event, point, type = PointerType.Mouse,
                    button = if (event == PointerEventType.Press || event == PointerEventType.Release) button else null,
                    buttons = PointerButtons(
                        isPrimaryPressed = down && button == PointerButton.Primary,
                        isSecondaryPressed = down && button == PointerButton.Secondary,
                        isTertiaryPressed = down && button == PointerButton.Tertiary,
                    ),
                    keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift, isAltPressed = alt),
                    scrollDelta = Offset(0f, delta),
                )
            }
            fun scroll(amount: Float) = pointer(PointerEventType.Scroll, shift = false, delta = amount)
            fun drag(dx: Float, shift: Boolean = true) {
                pointer(PointerEventType.Press, shift = shift)
                pointer(PointerEventType.Move, pivot + Offset(dx, 0f), shift = shift)
                pointer(PointerEventType.Release, pivot + Offset(dx, 0f), shift = shift)
            }
            view.rotate(true)
            view.mirror()
            view.pan(34f, -52f)
            val origin = FloatArray(2)
            view.screenToDoc(pivot.x, pivot.y, origin)
            fun assertPivot() {
                val point = FloatArray(2)
                view.screenToDoc(pivot.x, pivot.y, point)
                assertEquals(origin[0], point[0], .002f)
                assertEquals(origin[1], point[1], .002f)
            }
            scroll(-.25f)
            assertTrue(view.view.zoom in 1.04f..1.05f)
            repeat(3) { scroll(-.25f) }
            assertEquals(1.2f, view.view.zoom, .00001f)
            state.appearance.gestures = CanvasGestureOptions(wheelPercent = 50)
            repeat(2) { scroll(1f) }
            assertEquals(1f, view.view.zoom, .00001f)
            assertPivot()
            drag(149f)
            assertEquals(90f, view.view.rotation)
            assertPivot()
            state.appearance.gestures = CanvasGestureOptions(snapDegrees = 0f)
            drag(-1f)
            assertEquals(89.5f, view.view.rotation)
            assertPivot()
            val locked = view.view
            pointer(PointerEventType.Press)
            state.cancelShortcutInput()
            pointer(PointerEventType.Move, pivot + Offset(90f, 0f))
            pointer(PointerEventType.Release, pivot + Offset(90f, 0f))
            assertEquals(locked, view.view)
            view.locked = true
            drag(120f)
            scroll(-1f)
            assertEquals(locked, view.view)
            view.locked = false
            drag(30f, shift = false)
            assertEquals(locked.panX + 30f, view.view.panX)
            state.appearance.gestures = CanvasGestureOptions(rotation = false)
            drag(14f)
            assertEquals(locked.panX + 44f, view.view.panX, .001f)
            assertEquals(locked.rotation, view.view.rotation)
            assertTrue(pressed.isEmpty())

            val beforeInk = view.view
            // Exercise scrolling during an actual stroke, without the initial picker decision.
            state.sampling.longPressEnabled = false
            pointer(PointerEventType.Press, button = PointerButton.Primary, shift = false)
            assertEquals(listOf(StudioTool.Brush), pressed)
            pointer(PointerEventType.Scroll, button = PointerButton.Primary, shift = false, delta = -1f)
            assertFalse(ended)
            pointer(PointerEventType.Release, button = PointerButton.Primary, shift = false)
            assertEquals(beforeInk, view.view)
            assertTrue(ended)
            state.sampling.longPressEnabled = true
            for (button in listOf(PointerButton.Primary, PointerButton.Secondary)) {
                val alt = button == PointerButton.Primary
                pointer(PointerEventType.Press, button = button, shift = false, alt = alt)
                pointer(PointerEventType.Release, button = button, shift = false, alt = alt)
                assertEquals(StudioTool.Picker, pressed.last())
                assertEquals(pivot, state.sampling.samplePoint)
            }
        }
    }

    @Test fun layerFlashIgnoresRepeatedHiddenAndStaleSelections() {
        val layer = StudioLayer(42L, "Ink", true, false, 255)
        val doc = state.document.copy(layers = listOf(layer), active = 0)
        assertTrue(doc.canFlashLayer(9L))
        assertFalse(doc.canFlashLayer(layer.id))
        assertFalse(doc.canFlashLayer(null))
        assertFalse(doc.copy(width = 4097).canFlashLayer(9L))
        assertFalse(doc.copy(layers = listOf(layer.copy(visible = false))).canFlashLayer(9L))
        assertFalse(doc.copy(layers = listOf(layer.copy(opacity = 0))).canFlashLayer(9L))
        assertFalse(doc.copy(layers = listOf(layer.copy(isBackground = true))).canFlashLayer(9L))
        val group = layer.copy(id = 43L, visible = false, node = LayerNode(LayerKind.Group))
        val grouped = doc.copy(layers = listOf(layer.copy(node = LayerNode(depth = 1)), group))
        assertFalse(grouped.canFlashLayer(9L))
        assertFalse(grouped.copy(active = 1).canFlashLayer(9L))
        val flash = state.layerFlash
        assertNull(flash.begin(true, UiAnimationSpeed.NORMAL))
        flash.enabled = true
        assertNull(flash.begin(true, UiAnimationSpeed.OFF))
        assertNull(flash.begin(false, UiAnimationSpeed.NORMAL))
        val stale = assertNotNull(flash.begin(true, UiAnimationSpeed.NORMAL))
        val current = assertNotNull(flash.begin(true, UiAnimationSpeed.NORMAL))
        assertTrue(stale.cancelled)
        val mask = ImageBitmap(8, 8)
        flash.publish(stale, mask)
        assertNull(flash.image)
        flash.publish(current, mask)
        assertSame(mask, flash.image)
        flash.enabled = false
        assertTrue(current.cancelled)
        assertNull(flash.image)
    }

    @Test fun layerFlashStopsWhenAnimationsAreDisabledMidPulse() {
        val flash = state.layerFlash
        flash.enabled = true
        val request = assertNotNull(flash.begin(true, UiAnimationSpeed.NORMAL))
        flash.publish(request, ImageBitmap(4, 4))
        ImageComposeScene(8, 8, Density(1f)) {
            rememberStudioLayerFlash(state, Color.Magenta)
        }.withScene { scene ->
            scene.render(0L).close()
            assertNotNull(flash.image)
            state.appearance.speed = UiAnimationSpeed.OFF
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            assertTrue(request.cancelled)
            assertNull(flash.image)
        }
    }

    @Test fun layerFlashTintsOnlyTheTransformedLayerShapeUntilPenDown() {
        val layer = StudioLayer(42L, "Ink", true, false, 255)
        val doc = state.document.copy(width = 180, height = 120, layers = listOf(layer), active = 0)
        state.document = doc
        state.appearance.pixelGridEnabled = false
        state.appearance.speed = UiAnimationSpeed.NORMAL
        val mask = ImageBitmap(90, 60)
        Canvas(mask).drawRect(11f, 8f, 31f, 22f, Paint().apply { color = Color.Black })
        val flash = state.layerFlash
        flash.enabled = true
        ImageComposeScene(540, 400, Density(1f)) {
            StudioCanvas(state, input, { drawRect(Color.White, size = androidx.compose.ui.geometry.Size(180f, 120f)) })
        }.withScene { scene ->
            var time = 0L
            fun frame(): PixelMap {
                Snapshot.sendApplyNotifications()
                return scene.render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            }
            frame()
            val view = state.viewport
            view.rotate(true)
            view.mirror()
            view.zoom(false)
            view.pan(13f, -7f)
            frame()
            flash.publish(assertNotNull(flash.begin(true, state.appearance.speed)), mask)
            frame()
            val pixels = frame()
            val point = FloatArray(2)
            var inside = 0
            for (x in 0 until 540 step 6) for (y in 0 until 400 step 6) {
                view.screenToDoc(x + .5f, y + .5f, point)
                val (dx, dy) = point
                if (dx in 29f..55f && dy in 23f..37f) {
                    assertNotEquals(Color.White, pixels[x, y])
                    inside++
                } else if (dx in 2f..177f && dy in 2f..117f && (dx !in 15f..70f || dy !in 10f..55f)) {
                    assertEquals(Color.White, pixels[x, y])
                }
            }
            assertTrue(inside > 10)
            scene.sendPointerEvent(
                PointerEventType.Press, Offset(270f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary,
            )
            assertNull(flash.image)
            assertTrue(state.awaitingPick)
            assertTrue(points.isEmpty())
            scene.sendPointerEvent(
                PointerEventType.Release, Offset(270f, 200f), type = PointerType.Mouse,
                buttons = PointerButtons(), button = PointerButton.Primary,
            )
            assertEquals(1, points.size)
            assertSame(doc, state.document)
        }
    }

    @Test fun pendingPressCanBeCancelledOrBecomeAnImmediateStrokeWithoutLosingItsFirstPoint() {
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            val point = Offset(450f, 350f)
            fun send(type: PointerEventType, dx: Float = 0f) {
                scene.sendPointerEvent(
                    type, point + Offset(dx, 0f), type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
            }
            send(PointerEventType.Press)
            assertTrue(state.awaitingPick)
            state.cancelShortcutInput()
            send(PointerEventType.Release)
            assertTrue(points.isEmpty())
            assertFalse(ended)
            send(PointerEventType.Press)
            send(PointerEventType.Move, 1f)
            assertTrue(state.awaitingPick)
            send(PointerEventType.Move, 4f)
            assertFalse(state.awaitingPick)
            assertEquals(Offset(512f, 320f), points.first())
            assertEquals(2, points.size)
            send(PointerEventType.Release, 4f)
            assertTrue(ended)
            state.sampling.longPressEnabled = false
            send(PointerEventType.Press)
            assertFalse(state.awaitingPick)
            assertEquals(3, points.size)
            send(PointerEventType.Release)
        }
    }

    private fun ImageComposeScene.awaitLongRotation() {
        assertNotNull(state.keyboard.pendingPress)
        val start = System.nanoTime()
        while (state.keyboard.pendingPress != null && System.nanoTime() - start < 3_000_000_000L) {
            Thread.sleep(15)
            render(System.nanoTime()).close()
        }
        assertNull(state.keyboard.pendingPress)
        assertTrue(state.keyboard.contact)
    }

    @Test fun longPressRotationAnchorsAtFirstMoveAndNeverResetsOnRelease() {
        state.sampling.sensitivity = 5
        state.sampling.longPressAction = CanvasLongPress.RotateHold
        val adapter = object : CanvasInput by input {
            override fun longPressPick(x: Float, y: Float) = fail("Rotation cannot sample color")
        }
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, adapter, {}) }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.pan(25f, 0f)
            scene.primaryMouse(PointerEventType.Press, 0f, -120f)
            scene.awaitLongRotation()
            scene.primaryMouse(PointerEventType.Move, 120f, 0f)
            assertEquals(0f, state.viewport.view.rotation)
            scene.primaryMouse(PointerEventType.Move, 2f, 120f)
            val turned = state.viewport.view
            assertEquals(90f, turned.rotation)
            assertEquals(0f, turned.panX, .001f)
            assertEquals(25f, turned.panY, .001f)
            scene.primaryMouse(PointerEventType.Release, 2f, 120f)
            assertEquals(turned, state.viewport.view)
            assertFalse(state.keyboard.contact)
            scene.primaryMouse(PointerEventType.Press, 120f)
            scene.awaitLongRotation()
            scene.primaryMouse(PointerEventType.Release, 120f)
            assertEquals(turned, state.viewport.view)
            assertFalse(ended)
            assertTrue(points.isEmpty())
        }
    }

    @Test fun cancellingLongRotationStopsMovesAndFastDragsStillPaintFromDown() {
        state.sampling.sensitivity = 5
        state.sampling.longPressAction = CanvasLongPress.RotateHold
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            scene.primaryMouse(PointerEventType.Press, 0f, -120f)
            scene.awaitLongRotation()
            scene.primaryMouse(PointerEventType.Move, 120f)
            state.keyboard.cancel()
            scene.primaryMouse(PointerEventType.Move, 0f, 120f)
            scene.primaryMouse(PointerEventType.Release, 0f, 120f)
            assertEquals(0f, state.viewport.view.rotation)
            assertTrue(points.isEmpty())
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Move, 90f)
            scene.primaryMouse(PointerEventType.Release, 90f)
            assertEquals(Offset(512f, 320f), points.first())
            assertTrue(ended)
        }
    }

    @Test fun holdingEraserUsesOffsetLoupeAndTracksDragWithoutAnInkDown() {
        state.tool = StudioTool.Eraser
        state.sampling.sensitivity = 5
        val tools = mutableListOf<StudioTool>()
        val adapter = object : CanvasInput by input {
            override fun longPressPick(x: Float, y: Float) {
                tools += StudioTool.Picker
                points += Offset(x, y)
            }
        }
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, adapter, {}) }.withScene { scene ->
            scene.render(0L).close()
            val press = Offset(450f, 414f)
            scene.sendPointerEvent(
                PointerEventType.Press, press, type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary,
            )
            assertTrue(state.awaitingPick)
            assertTrue(points.isEmpty())
            val start = System.nanoTime()
            while (tools.isEmpty() && System.nanoTime() - start < 3_000_000_000L) {
                Thread.sleep(15)
                scene.render(System.nanoTime() - start).close()
            }
            assertEquals(listOf(StudioTool.Picker), tools)
            assertEquals(Offset(450f, 350f), state.sampling.samplePoint)
            assertEquals(listOf(Offset(512f, 320f)), points)
            val end = press + Offset(40f, 0f)
            scene.sendPointerEvent(
                PointerEventType.Move, end, type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true),
            )
            assertEquals(Offset(490f, 350f), state.sampling.samplePoint)
            scene.sendPointerEvent(
                PointerEventType.Release, end, type = PointerType.Mouse,
                buttons = PointerButtons(), button = PointerButton.Primary,
            )
            assertTrue(ended)
            assertFalse(state.awaitingPick)
            assertEquals(2, points.size)
        }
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

    @Test fun exitClearsTheBrushRingAndAnchorsAfterHoverOrLiftUntilTheMouseReturns() {
        state.tool = StudioTool.Brush
        state.diameter = 40f
        state.appearance.cursor = CursorPreferences(brushMode = 2, style = 0)
        state.sampling.longPressEnabled = false
        // The right 120 px belong to a panel outside the canvas but inside the host window.
        ImageComposeScene(1020, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) }, Modifier.padding(end = 120.dp))
        }.withScene { scene ->
            scene.render(0L).close()
            Snapshot.sendApplyNotifications()
            scene.render(8_000_000L).close()
            var time = 8_000_000L
            fun ringAt(point: Offset): Boolean {
                // Hover-only mode changes the pointer icon at contact boundaries. Let recomposition settle.
                repeat(2) {
                    Snapshot.sendApplyNotifications()
                    time += 16_000_000L
                    scene.render(time).close()
                }
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                return scene.render(time).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    val x = point.x.toInt()
                    val y = point.y.toInt()
                    (y - 24..y + 24).any { row -> (x - 24..x + 24).any { col -> pixels[col, row] != Color.White } }
                }
            }
            val first = Offset(320f, 350f)
            scene.sendPointerEvent(PointerEventType.Move, first, type = PointerType.Mouse)
            assertTrue(ringAt(first))
            // Some hosts report the last inside coordinate when the pointer leaves the entire window.
            scene.sendPointerEvent(PointerEventType.Exit, first, type = PointerType.Mouse)
            assertFalse(ringAt(first))
            assertEquals(Offset.Unspecified, state.keyboard.drag.pointer)
            assertTrue(points.isEmpty())

            val next = Offset(550f, 350f)
            scene.sendPointerEvent(PointerEventType.Move, next, type = PointerType.Mouse)
            assertTrue(ringAt(next))
            assertFalse(ringAt(first))
            scene.primaryMouse(PointerEventType.Press, 100f)
            assertFalse(ringAt(next))
            scene.primaryMouse(PointerEventType.Release, 100f)
            assertTrue(ended)
            assertTrue(ringAt(next), "Hover did not resume after mouse release at ${state.keyboard.drag.pointer}")
            scene.sendPointerEvent(PointerEventType.Exit, next, type = PointerType.Mouse)
            assertFalse(ringAt(next))
            assertEquals(Offset.Unspecified, state.keyboard.drag.pointer)

            // Replaying the busy and document updates of an undo must not resurrect a hover.
            state.busy = true
            assertFalse(ringAt(next))
            state.document = state.document.copy(canRedo = true)
            state.busy = false
            assertFalse(ringAt(next))
            checkKeyboardZoom(Key.Equals, Offset(450f, 350f), 1.2f)
            assertFalse(ringAt(next))
            scene.sendPointerEvent(PointerEventType.Move, first, type = PointerType.Mouse)
            assertTrue(ringAt(first))
            checkKeyboardZoom(Key.Minus, first, 1f)
            state.busy = true
            scene.sendPointerEvent(PointerEventType.Exit, first, type = PointerType.Mouse)
            state.busy = false
            assertEquals(Offset.Unspecified, state.keyboard.drag.pointer)
            scene.sendPointerEvent(PointerEventType.Move, first, type = PointerType.Mouse)
            assertTrue(ringAt(first))
            scene.sendPointerEvent(PointerEventType.Move, Offset(965f, 350f), type = PointerType.Mouse)
            assertFalse(ringAt(first))
            assertEquals(Offset.Unspecified, state.keyboard.drag.pointer)
            checkKeyboardZoom(Key.Equals, Offset(450f, 350f), 1.2f)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun draggingOutsideKeepsTheOriginalStrokeUntilReleaseInsideOrOutside() {
        fun send(type: KeyEventType) = studioKey(state, KeyEvent(Key.Q, type), false, { fail() }, { fail() })
        state.tool = StudioTool.Brush
        state.sampling.longPressEnabled = false
        ImageComposeScene(900, 700, Density(1f)) { StudioCanvas(state, input, {}) }.withScene { scene ->
            scene.render(0L).close()
            Snapshot.sendApplyNotifications()
            scene.render(8_000_000L).close()
            fun inDocument(dx: Float): Offset {
                val out = FloatArray(2)
                state.viewport.screenToDoc(450f + dx, 350f, out)
                return Offset(out[0], out[1])
            }
            for (release in listOf(510f, 110f)) {
                points.clear()
                ended = false
                scene.primaryMouse(PointerEventType.Press)
                scene.primaryMouse(PointerEventType.Move, 490f)
                assertTrue(state.keyboard.contact)
                assertFalse(ended)
                assertEquals(inDocument(0f), points.first())
                assertEquals(inDocument(490f), points.last())
                if (release < 450f) scene.primaryMouse(PointerEventType.Move, 125f)
                scene.primaryMouse(PointerEventType.Release, release)
                assertEquals(inDocument(release), points.last())
                assertTrue(ended)
                assertFalse(state.keyboard.contact)
                assertTrue(send(KeyEventType.KeyDown))
                val anchor = assertNotNull(state.windows.temporaryColor)
                val inside = release < 450f
                assertEquals(if (inside) 450f + release else null, anchor.xPx)
                assertEquals(if (inside) 350f else null, anchor.yPx)
                assertTrue(send(KeyEventType.KeyUp))
                val pivot = if (inside) Offset(450f + release, 350f) else Offset(450f, 350f)
                checkKeyboardZoom(Key.Equals, pivot, 1.2f)
                checkKeyboardZoom(Key.Minus, pivot, 1f)
            }
        }
    }

    @Test fun hoverDotRespondsToBrushAndEraserModesWithoutMovingThePointer() {
        state.tool = StudioTool.Brush
        state.appearance.cursor = CursorPreferences(brushMode = 2, eraserMode = 0, style = 2)
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            val sample = scene.pixelSampler()
            // Settle layout and focus before sending the only hover event.
            sample()
            scene.sendPointerEvent(PointerEventType.Move, Offset(450f, 350f), type = PointerType.Mouse)
            fun dotShown(): Boolean {
                val pixels = sample()
                return (446..454).any { x -> (346..354).any { y -> pixels[x, y] != Color.White } }
            }
            assertTrue(dotShown())
            state.tool = StudioTool.Eraser
            assertFalse(dotShown())
            state.appearance.cursor = state.appearance.cursor.copy(eraserMode = 3)
            assertTrue(dotShown())
            state.appearance.cursor = state.appearance.cursor.copy(style = 4)
            assertFalse(dotShown())
        }
    }

    @Test fun fillWaitsForTheSameScreenThresholdAsColorSelection() {
        state.tool = StudioTool.Fill
        for (scale in listOf(1f, 2f)) {
            ImageComposeScene(900, 700, Density(scale)) {
                StudioCanvas(state, input, {})
            }.withScene { scene ->
                scene.pixelSampler()()
                points.clear()
                ended = false
                scene.primaryMouse(PointerEventType.Press)
                scene.primaryMouse(PointerEventType.Move, dx = 11f * scale)
                assertEquals(1, points.size)
                assertFalse(state.toleranceDrag.visible)
                scene.primaryMouse(PointerEventType.Release, dx = 11f * scale)
                assertTrue(ended)
                assertEquals(1, points.size)

                points.clear()
                ended = false
                val initial = state.sampling.fill.tolerance
                scene.primaryMouse(PointerEventType.Press)
                scene.primaryMouse(PointerEventType.Move, dy = 12f * scale)
                assertTrue(state.toleranceDrag.visible)
                assertEquals(2, points.size)
                assertEquals(initial, state.sampling.fill.tolerance)
                scene.primaryMouse(PointerEventType.Move, dx = 25f * scale, dy = 12f * scale)
                assertEquals(initial + 10, state.sampling.fill.tolerance)
                scene.primaryMouse(PointerEventType.Release, dx = 25f * scale, dy = 12f * scale)
                assertTrue(ended)
                assertFalse(state.toleranceDrag.visible)
            }
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun releaseBeyondTheTapRadiusWithoutADragDoesNotCommitOrStartAPreview() {
        var cancellations = 0
        val capture = object : CanvasInput by input {
            override fun cancel() { cancellations++ }
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, capture, {})
        }.withScene { scene ->
            scene.pixelSampler()()
            for (tool in listOf(StudioTool.Fill, StudioTool.MagicWand, StudioTool.SelectSimilar)) {
                state.tool = tool
                points.clear()
                val before = cancellations
                // Mouse hover synthesizes an extra move before an up at a different position.
                fun touch(x: Float, pressed: Boolean) =
                    listOf(ComposeScenePointer(PointerId(1), Offset(x, 350f), pressed, PointerType.Touch))
                scene.sendPointerEvent(PointerEventType.Press, touch(450f, true))
                scene.sendPointerEvent(PointerEventType.Release, touch(462f, false))
                assertEquals(before + 1, cancellations, tool.name)
                assertEquals(1, points.size)
                assertFalse(ended)
                assertFalse(state.toleranceDrag.visible)
            }
        }
    }

    private fun toolTolerance() =
        if (state.tool == StudioTool.Fill) state.sampling.fill.tolerance else state.selectionOptions.tolerance

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun touchLiftCommitsTheLastPreviewedToleranceWithoutSamplingANewValue() {
        val commits = mutableListOf<Int>()
        val capture = object : CanvasInput by input {
            override fun up() { commits += toolTolerance() }
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, capture, {})
        }.withScene { scene ->
            scene.pixelSampler()()
            fun touch(type: PointerEventType, x: Float) {
                val point = ComposeScenePointer(
                    PointerId(1), Offset(x, 350f), type != PointerEventType.Release, PointerType.Touch,
                )
                scene.sendPointerEvent(type, listOf(point))
            }
            for (tool in listOf(StudioTool.Fill, StudioTool.MagicWand, StudioTool.SelectSimilar)) {
                state.tool = tool
                points.clear()
                commits.clear()
                val initial = toolTolerance()
                touch(PointerEventType.Press, 450f)
                touch(PointerEventType.Move, 462f)
                touch(PointerEventType.Move, 487f)
                assertEquals(initial + 10, toolTolerance())
                touch(PointerEventType.Release, 437f)
                assertEquals(listOf(initial + 10), commits, tool.name)
                assertEquals(initial + 10, toolTolerance())
                assertEquals(3, points.size)
                assertFalse(state.toleranceDrag.active)
            }
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun secondFingerRestoresTheOriginalToleranceBeforeCancellingThePreview() {
        val cancellations = mutableListOf<Int>()
        val capture = object : CanvasInput by input {
            override fun cancel() { cancellations += toolTolerance() }
        }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, capture, {})
        }.withScene { scene ->
            scene.pixelSampler()()
            fun finger(id: Long, x: Float, pressed: Boolean = true) =
                ComposeScenePointer(PointerId(id), Offset(x, 350f), pressed, PointerType.Touch)
            for (tool in listOf(StudioTool.Fill, StudioTool.MagicWand, StudioTool.SelectSimilar)) {
                state.tool = tool
                cancellations.clear()
                val initial = toolTolerance()
                scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, 450f)))
                scene.sendPointerEvent(PointerEventType.Move, listOf(finger(1, 462f)))
                scene.sendPointerEvent(PointerEventType.Move, listOf(finger(1, 487f)))
                assertEquals(initial + 10, toolTolerance())
                scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, 487f), finger(2, 320f)))
                assertEquals(listOf(initial), cancellations, tool.name)
                assertFalse(state.toleranceDrag.active)
                scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, 487f), finger(2, 320f, false)))
                scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, 437f, false)))
                assertEquals(initial, toolTolerance())
                assertFalse(ended)
            }
        }
    }

    @Test fun colorSelectionFlashesTheDocumentSeedOnTapAndDragReleaseOnly() {
        state.tool = StudioTool.MagicWand
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawRect(Color.Black) })
        }.withScene { scene ->
            fun frame(): PixelMap {
                // A pointer event may arrive with a previous draw still queued in ImageComposeScene.
                // Drain that frame before sampling the new state, including the negative assertions.
                Snapshot.sendApplyNotifications()
                scene.render(System.nanoTime()).close()
                Snapshot.sendApplyNotifications()
                return scene.render(System.nanoTime()).use { it.toComposeImageBitmap().toPixelMap() }
            }
            frame()
            state.viewport.reset(actual = true)
            frame()
            scene.primaryMouse(PointerEventType.Press)
            assertEquals(Color.Black, frame()[456, 350])
            scene.primaryMouse(PointerEventType.Release)
            assertEquals(listOf(Offset(512f, 320f)), points)
            assertTrue(ended)
            val tap = frame()
            assertTrue(tap[456, 350].red in 0.8f..0.9f)
            assertEquals(Color.Black, tap[450, 350])

            state.tool = StudioTool.SelectSimilar
            scene.primaryMouse(PointerEventType.Press, 40f)
            scene.primaryMouse(PointerEventType.Move, 60f)
            scene.primaryMouse(PointerEventType.Release, 80f)
            val drag = frame()
            assertTrue(drag[496, 350].red in 0.8f..0.9f)
            assertEquals(Color.Black, drag[536, 350])
            assertEquals(Color.Black, drag[456, 350])
            state.viewport.pan(20f, 0f)
            assertTrue(frame()[516, 350].red > .8f)
            val start = System.nanoTime()
            while (frame()[516, 350] != Color.Black && System.nanoTime() - start < 2_000_000_000L) {
                Thread.sleep(25)
            }
            assertEquals(Color.Black, frame()[516, 350])
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Move, 20f)
            state.busy = true
            scene.primaryMouse(PointerEventType.Release, 20f)
            state.busy = false
            assertEquals(Color.Black, frame()[456, 350])
            state.tool = StudioTool.Fill
            scene.primaryMouse(PointerEventType.Press)
            scene.primaryMouse(PointerEventType.Release)
            assertEquals(Color.Black, frame()[456, 350])
        }
    }

    @Test fun horizontalToleranceChangesReachMoveBeforeReleaseAndRestoreBeforeCancellation() {
        state.tool = StudioTool.MagicWand
        val previews = mutableListOf<Int>()
        val applied = mutableListOf<Int>()
        val cancelled = mutableListOf<Int>()
        val adapter = object : CanvasInput by input {
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) {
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
            for (tool in listOf(StudioTool.MagicWand, StudioTool.SelectSimilar)) {
                state.tool = tool
                send(PointerEventType.Press, 450)
                send(PointerEventType.Move, 461)
                send(PointerEventType.Release, 461)
                assertTrue(previews.isEmpty())
                assertFalse(state.toleranceDrag.visible)
            }
            assertEquals(listOf(24, 24), applied)
            state.tool = StudioTool.MagicWand
            send(PointerEventType.Press, 450)
            send(PointerEventType.Move, 461)
            assertTrue(previews.isEmpty())
            send(PointerEventType.Move, 462)
            assertTrue(state.toleranceDrag.visible)
            assertEquals(listOf(24), previews)
            send(PointerEventType.Move, 487)
            send(PointerEventType.Release, 492)
            assertEquals(listOf(24, 34, 36), previews)
            assertEquals(listOf(24, 24, 36), applied)
            assertFalse(state.toleranceDrag.visible)
            state.tool = StudioTool.SelectSimilar
            send(PointerEventType.Press, 450)
            send(PointerEventType.Move, 439)
            assertEquals(3, previews.size)
            send(PointerEventType.Move, 438)
            send(PointerEventType.Move, 413)
            assertEquals(listOf(36, 26), previews.takeLast(2))
            state.busy = true
            send(PointerEventType.Move, 400)
            assertFalse(state.toleranceDrag.visible)
            assertEquals(36, cancelled.last())
            send(PointerEventType.Release, 400)
            assertEquals(3, applied.size)
        }
    }

    private inner class EnclosureInput : CanvasInput by input {
        override var enclosePreview by mutableStateOf<FreehandPath?>(null)
        var cancelled = false

        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) {
            assertEquals(StudioTool.EncloseFill, tool)
            enclosePreview = FreehandPath(state.document).apply { append(x, y) }
        }

        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) {
            enclosePreview?.append(x, y)
        }

        override fun up() {
            ended = true
            enclosePreview = null
        }

        override fun cancel() {
            if (enclosePreview != null) cancelled = true
            enclosePreview = null
        }
    }

    @Test fun enclosureDrawsTheClosingEdgeWithoutStripesAndHonorsTheOriginalSelectionMode() {
        state.tool = StudioTool.EncloseFill
        state.document = state.document.copy(selection = CanvasArea(565, 360, 40, 36))
        state.appearance.speed = UiAnimationSpeed.OFF
        val adapter = EnclosureInput()
        val captured = LassoInput(state, adapter) { _, _ -> fail("Unexpected selection") }
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, captured, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            fun send(type: PointerEventType, x: Float, y: Float) {
                scene.sendPointerEvent(
                    type, Offset(x, y), type = PointerType.Mouse,
                    buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                    button = if (type == PointerEventType.Move) null else PointerButton.Primary,
                )
            }
            fun frame(ms: Long): PixelMap {
                Snapshot.sendApplyNotifications()
                return scene.render(ms * 1_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            }
            fun PixelMap.saved() = (510..535).any { x -> (388..392).any { y -> this[x, y] != Color.White } }
            fun PixelMap.closing(x: Int = 375) = (310..414).map { y -> this[x, y].toArgb() }
            frame(0)
            state.viewport.reset(actual = true)
            frame(16)
            send(PointerEventType.Press, 375.25f, 286.25f)
            assertTrue(frame(32).saved())
            send(PointerEventType.Move, 535.75f, 286.25f)
            send(PointerEventType.Move, 375.25f, 446.75f)
            val preview = frame(48)
            // At 100%, the 1024 px document extends 62 px beyond each side of the 900 px viewport.
            assertEquals(437.25f, assertNotNull(captured.enclosePreview?.outline()).getBounds().left, .001f)
            assertFalse(preview.saved())
            assertTrue(preview.closing().any { it != Color.White.toArgb() })
            assertEquals(Color.White, preview[300, 350])
            assertEquals(Color.White, preview[420, 310])
            assertEquals(preview.closing(), frame(320).closing())
            state.selectionMode = 1
            assertTrue(frame(336).saved())
            state.appearance.speed = UiAnimationSpeed.NORMAL
            // Let the transition start and publish frames while the pointer remains still.
            for (ms in 352L..640L step 48) {
                Snapshot.sendApplyNotifications()
                scene.render(ms * 1_000_000L).close()
            }
            assertNotEquals(preview.closing(), frame(684).closing())
            state.viewport.mirror()
            val mirrored = frame(700)
            assertTrue(mirrored.closing(524).any { it != Color.White.toArgb() })
            state.viewport.mirror()
            state.selectionMode = 0
            send(PointerEventType.Release, 375.25f, 446.75f)
            val after = frame(716)
            assertTrue(ended)
            assertTrue(after.saved())
            assertTrue(after.closing().all { it == Color.White.toArgb() })
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun secondTouchCancelsTheCapturedEnclosureBeforeEitherPointerLifts() {
        state.tool = StudioTool.EncloseFill
        val adapter = EnclosureInput()
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, adapter, {})
        }.withScene { scene ->
            scene.render(0L).close()
            Snapshot.sendApplyNotifications()
            scene.render(16_000_000L).close()
            fun finger(id: Long, down: Boolean) = ComposeScenePointer(
                PointerId(id), Offset(300f + id * 50f, 350f), down, PointerType.Touch,
            )
            scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, true)))
            assertNotNull(adapter.enclosePreview)
            scene.sendPointerEvent(PointerEventType.Press, listOf(finger(1, true), finger(2, true)))
            assertTrue(adapter.cancelled)
            assertNull(adapter.enclosePreview)
            scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, true), finger(2, false)))
            scene.sendPointerEvent(PointerEventType.Release, listOf(finger(1, false)))
            assertFalse(ended)
        }
    }

    @Test fun previewKeepsTheCombinedSelectionInteriorClearInEveryMode() {
        state.appearance.speed = UiAnimationSpeed.OFF
        state.tool = StudioTool.Select
        state.document = state.document.copy(selection = CanvasArea(392, 240, 160, 160))
        state.selectionPreview = CanvasArea(472, 240, 160, 160)
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.reset(actual = true)
            fun sample(mode: Int, time: Long): List<Boolean> {
                state.selectionMode = mode
                Snapshot.sendApplyNotifications()
                return scene.render(time * 1_000_000L).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    // Original only, intersection, live only, outside both.
                    listOf(360, 450, 530, 630).map { pixels[it, 350] == Color.White }
                }
            }
            assertEquals(listOf(false, true, true, false), sample(0, 16))
            assertEquals(listOf(true, true, true, false), sample(1, 32))
            assertEquals(listOf(true, false, false, false), sample(2, 48))
            assertEquals(listOf(false, true, false, false), sample(3, 64))
            state.tool = StudioTool.MagicWand
            state.colorPreviewVisible = true
            assertEquals(listOf(false, true, true, false), sample(2, 80))
            state.colorPreviewVisible = false
            state.selectionPreview = null
            assertEquals(listOf(true, true, false, false), sample(2, 96))
        }
    }

    @Test fun selectionFlashesOnceAndAntsKeepMovingOnTheBrushUntilAnimationIsDisabled() {
        state.appearance.speed = UiAnimationSpeed.NORMAL
        state.tool = StudioTool.Brush
        val area = CanvasArea(392, 240, 160, 160)
        ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            scene.render(0L).close()
            state.viewport.reset(actual = true)
            fun row(time: Long, y: Int): List<Color> {
                // Deliver the animation tick before sampling its draw invalidation.
                Snapshot.sendApplyNotifications()
                scene.render((time - 1) * 1_000_000L).close()
                Snapshot.sendApplyNotifications()
                return scene.render(time * 1_000_000L).use { frame ->
                    val pixels = frame.toComposeImageBitmap().toPixelMap()
                    assertEquals(Color.White, pixels[290, 350])
                    (360 until 460).map { pixels[it, y] }
                }
            }
            state.document = state.document.copy(selection = area)
            row(16, 270)
            row(32, 270)
            assertTrue(row(160, 268).any { it != Color.White })
            assertTrue(row(512, 268).all { it == Color.White })
            val first = row(528, 270)
            assertTrue(first.any { it.red < .9f })
            assertNotEquals(first, row(1128, 270))
            state.document = state.document.copy(selection = area.copy(), modified = true)
            row(1144, 268)
            assertTrue(row(1264, 268).all { it == Color.White })
            state.appearance.speed = UiAnimationSpeed.OFF
            val fixed = row(1400, 270)
            assertTrue(fixed.any { it.red < .9f })
            assertEquals(fixed, row(2000, 270))
            state.document = state.document.copy(selection = null)
            assertTrue(row(2016, 270).all { it == Color.White })
        }
    }

    @Test fun filterLibraryAndPreviewRetainSelectionStripesAndBrushOutlineButTransformHidesBoth() {
        state.tool = StudioTool.Select
        state.appearance.speed = UiAnimationSpeed.OFF
        val layer = StudioLayer(1L, "Ink", true, false, 255)
        state.document = state.document.copy(
            layers = listOf(layer), active = 0, selection = CanvasArea(392, 240, 160, 160),
        )
        var edit by mutableStateOf<StudioCanvasEdit?>(null)
        var preview by mutableStateOf<ImageBitmap?>(null)
        val filter = StudioCanvasFilter(state.document, listOf(0), { preview }, {}, {}, {})
        ImageComposeScene(900, 700, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) }, edit = edit)
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            // At actual size the selection extends from (330, 270) to (490, 430).
            fun PixelMap.edge() = (360..460).map { this[it, 270] }
            pixels()
            state.viewport.reset(actual = true)
            val live = pixels()
            assertTrue(live[290, 350].red < 1f)
            assertEquals(Color.White, live[450, 350])
            edit = filter
            val library = pixels()
            assertEquals(live[290, 350], library[290, 350])
            assertEquals(live.edge(), library.edge())
            filter.select(LayerAdjustment.Invert)
            preview = ImageBitmap(1024, 640).also {
                Canvas(it).drawRect(0f, 0f, 1024f, 640f, Paint().apply { color = Color.Yellow })
            }
            val adjusted = pixels()
            assertEquals(Color.Yellow, adjusted[450, 350])
            assertTrue(adjusted[290, 350].red < 1f)
            state.tool = StudioTool.Brush
            val brush = pixels()
            assertEquals(Color.Yellow, brush[290, 350])
            assertTrue(brush.edge().any { it.red < .9f })
            state.tool = StudioTool.Select
            edit = StudioCanvasTransform(CanvasArea(600, 240, 80, 80), { null }, {}, {}, {})
            val transform = pixels()
            assertEquals(Color.White, transform[290, 350])
            assertTrue(transform.edge().all { it == Color.White })
            edit = null
            assertEquals(live.edge(), pixels().edge())
        }
    }

    @Test fun filterPreviewKeepsPixelGridAndCompositionGuidesAtHighZoom() {
        val layer = StudioLayer(1L, "Ink", true, false, 255)
        state.document = state.document.copy(layers = listOf(layer), active = 0)
        val bitmap = ImageBitmap(1024, 640)
        Canvas(bitmap).drawRect(0f, 0f, 1024f, 640f, Paint().apply { color = Color.Black })
        val filter = StudioCanvasFilter(state.document, listOf(0), { bitmap }, {}, {}, {}, Command.Invert)
        ImageComposeScene(800, 560, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            StudioCanvas(state, input, { drawRect(Color.White) }, edit = filter)
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            pixels()
            state.viewport.reset(actual = true)
            repeat(17) { state.viewport.zoom(true) }
            state.appearance.pixelGridEnabled = true
            assertTrue(pixels().gridVisible())
            state.appearance.pixelGridEnabled = false
            state.guides = StudioGuides(composition = setOf(CompositionGuide.CENTER))
            val guides = pixels()
            assertEquals(Color.Black, guides[380, 250])
            assertTrue((399..401).any { guides[it, 250].red > guides[it, 250].green })
            state.guides = StudioGuides()
            assertEquals(Color.Black, pixels()[400, 250])
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun featheredSelectionStripesUseFractionalCoverageInTheCanvasAndCombinedPreviews() {
        state.tool = StudioTool.Select
        state.shortcuts = StudioShortcuts.decode(
            "selection_replace\tF4\nselection_add\tF5\nselection_sub\tF6\nselection_intersect\tF7",
        )
        fun mode(key: Key) {
            fun send(type: KeyEventType) = studioKey(state, KeyEvent(key, type), true, { fail() }, { fail() })
            assertTrue(send(KeyEventType.KeyDown))
            send(KeyEventType.KeyUp)
        }
        state.appearance.speed = UiAnimationSpeed.OFF
        state.document = state.document.copy(selection = CanvasArea(256, 0, 768, 640))
        // Same A8 transfer as the engine. Each band covers one quarter of the document at any zoom.
        fun overlay(vararg inverse: Int): ImageBitmap {
            val bitmap = Bitmap()
            val bytes = ByteArray(16 * 10) { inverse[(it % 16) / 4].toByte() }
            assertTrue(bitmap.installPixels(ImageInfo(16, 10, ColorType.ALPHA_8, ColorAlphaType.PREMUL), bytes, 16))
            return bitmap.setImmutable().asComposeImageBitmap()
        }
        state.selectionMaskImage = overlay(255, 191, 127, 0)
        ImageComposeScene(900, 700, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            pixels()
            state.viewport.reset(actual = true)
            // Pick the same stripe phase in each band, away from outlines and tile boundaries.
            fun PixelMap.darkness(x: Int, y: Int = 350) = 1f - this[x, y].red
            val original = pixels()
            val full = original.darkness(144)
            assertTrue(full > .05f)
            assertEquals(full * .75f, original.darkness(360), .01f)
            assertEquals(full * .5f, original.darkness(540), .01f)
            assertEquals(0f, original.darkness(756))
            state.viewport.mirror()
            val mirrored = pixels()
            assertEquals(0f, mirrored.darkness(144))
            assertEquals(full, mirrored.darkness(756), .01f)
            state.viewport.rotateQuarter(true)
            val rotated = pixels()
            assertEquals(0f, rotated.darkness(450, 44))
            assertTrue(rotated.darkness(450, 656) > .05f)
            state.viewport.reset(actual = true)
            state.selectionPreview = CanvasArea(512, 200, 200, 240)
            mode(Key.F5)
            val added = pixels()
            assertEquals(0f, added.darkness(540))
            assertEquals(full * .75f, added.darkness(360), .01f)
            mode(Key.F6)
            val cut = pixels()
            assertEquals(full, cut.darkness(540), .01f)
            assertEquals(full * .75f, cut.darkness(360), .01f)
            mode(Key.F7)
            val overlap = pixels()
            assertEquals(full * .5f, overlap.darkness(540), .01f)
            assertEquals(full, overlap.darkness(360), .01f)
            mode(Key.F4)
            val replaced = pixels()
            assertEquals(0f, replaced.darkness(540))
            assertEquals(full, replaced.darkness(360), .01f)
            // Color previews are already merged by the engine, regardless of the selected combine mode.
            mode(Key.F7)
            state.tool = StudioTool.MagicWand
            state.colorPreviewVisible = true
            state.selectionPreviewMask = overlay(255, 0, 191, 255)
            val preview = pixels()
            assertEquals(0f, preview.darkness(360))
            assertEquals(full * .75f, preview.darkness(540), .01f)
            state.selectionPreview = null
            state.colorPreviewVisible = false
            state.selectionPreviewMask = null
            assertEquals(original.darkness(540), pixels().darkness(540), .01f)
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

    @Test fun polygonMarkersFollowFractionalVerticesAtHighZoomAndAfterMirroring() {
        state.appearance.speed = UiAnimationSpeed.OFF
        state.appearance.pixelGridEnabled = false
        state.tool = StudioTool.SelectPolygon
        val vertices = listOf(Offset(507.75f, 316.75f), Offset(516.75f, 316.75f), Offset(515.75f, 324.75f))
        ImageComposeScene(900, 700, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            StudioCanvas(state, input, { drawRect(Color.Black) })
        }.withScene { scene ->
            val frame = scene.pixelSampler()
            frame()
            val view = state.viewport
            view.reset(actual = true)
            view.applyGesture(view.view.copy(zoom = 16f * view.view.zoom))
            fun PixelMap.at(point: Offset, dx: Int = 0): Color {
                val center = view.docToScreen(point)
                return this[center.x.toInt() + dx, center.y.toInt()]
            }
            val first = vertices.first()
            assertTrue(state.lasso.addVertex(state.document, first))
            val start = frame()
            assertEquals(Color.White, start.at(first))
            assertEquals(Color.Black, start.at(Offset(507f, 316f)))
            val ring = start.at(first, 7)
            assertNotEquals(Color.Black, ring)
            state.selectionMode = 2
            assertEquals(ring, frame().at(first, 7))
            assertTrue(state.lasso.addVertex(state.document, vertices[1]))
            assertEquals(Color.White, frame().at(vertices[1]))
            assertTrue(state.lasso.addVertex(state.document, vertices[2]))
            view.mirror()
            view.rotate(clockwise = true)
            val closed = frame()
            for (point in vertices) {
                assertEquals(Color.White, closed.at(point), "Vertex $point at ${view.docToScreen(point)}")
            }
            state.lasso.undo()
            val open = frame()
            assertEquals(Color.White, open.at(vertices[1]))
            assertEquals(Color.Black, open.at(vertices[2]))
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
        // Keep recomposition on the test caller while stepping the first frame of each outline.
        ImageComposeScene(900, 700, Density(1f), coroutineContext = Dispatchers.Unconfined) {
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
            val triangle = SelectionShape.Lasso(listOf(0, 0, 160, 0, 0, 160))
            Snapshot.withMutableSnapshot {
                state.tool = StudioTool.Lasso
                state.selectionPreview = area.copy(shape = triangle)
            }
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

    @Test fun magnificationAndPixelGridChangeTheLiveViewWithoutChangingTheDocument() {
        val document = state.document
        val bitmap = ImageBitmap(document.width, document.height)
        val paint = Paint().apply { color = Color.Black }
        Canvas(bitmap).apply {
            drawRect(0f, 0f, 512f, 640f, paint)
            paint.color = Color.White
            drawRect(512f, 0f, 1024f, 640f, paint)
        }
        val frame = listOf(DisplayTile(bitmap, IntOffset.Zero, Rect(0f, 0f, 1024f, 640f)))
        val options = state.appearance
        options.canvasDisplay = options.canvasDisplay.copy(grid = false)
        options.canvasBackground = Color.Black
        var quality = FilterQuality.None
        // Drain viewport effects on the same thread as the frame sampled after each zoom.
        ImageComposeScene(800, 560, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            StudioCanvas(state, input, {
                quality = it
                drawDisplayTiles(frame, it)
            })
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            pixels()
            assertTrue(state.viewport.scale < 1f)
            pixels()
            assertEquals(FilterQuality.Low, quality)
            state.viewport.reset(actual = true)
            state.viewport.zoom(true)
            assertFalse(pixels().gridVisible())
            assertEquals(FilterQuality.None, quality)
            repeat(16) { state.viewport.zoom(true) }
            assertTrue(state.viewport.scale >= 8f)
            assertTrue(pixels().gridVisible())
            options.pixelGridEnabled = false
            val sharp = pixels()
            assertFalse(sharp.gridVisible())
            assertEquals(Color.Black, sharp[399, 280])
            assertEquals(Color.White, sharp[400, 280])
            options.magnificationInterpolation = true
            assertTrue(pixels()[399, 280].red in .2f..0.8f)
            assertEquals(FilterQuality.Low, quality)
            options.magnificationInterpolation = false
            options.pixelGridEnabled = true
            state.viewport.rotate(clockwise = true)
            state.viewport.mirror()
            state.viewport.pan(12f, -20f)
            assertTrue(pixels().gridVisible())
            state.viewport.pan(100_000f, 0f)
            assertFalse(pixels().gridVisible())
            assertSame(document, state.document)
            assertTrue(points.isEmpty())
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

    @Test fun cameraGuideFollowsTheWorkspaceWithoutMovingTheDocumentOrChangingInputCoordinates() {
        val pose = CameraKey(4, tx = 170f, ty = 100f, scale = 2f, rotDeg = 30f)
        state.animation.timeline = RasterTimeline(
            24, 0, 8, 4, listOf(RasterTrack(0, listOf(RasterKeyframe(0, "exposure")))), camera = listOf(pose),
        )
        ImageComposeScene(800, 620, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            pixels()
            val view = state.viewport
            val framing = CameraFraming(1024, 640, pose)
            val midpoint = (framing.corners[0] + framing.corners[1]) / 2f
            fun verify() {
                val point = view.docToScreen(midpoint)
                val before = view.view
                state.animation.cameraEnabled = true
                val guide = pixels()
                state.animation.cameraEnabled = false
                val plain = pixels()
                assertEquals(before, view.view)
                val x = point.x.toInt()
                val y = point.y.toInt()
                val changed = (x - 8..x + 8).any { u ->
                    (y - 8..y + 8).any { v -> guide[u, v] != plain[u, v] }
                }
                assertTrue(changed, "Missing camera guide near $point")
                val center = view.docToScreen(framing.focus)
                assertEquals(Color.White, guide[center.x.toInt(), center.y.toInt()])
                val doc = FloatArray(2)
                view.screenToDoc(point.x, point.y, doc)
                assertEquals(midpoint.x, doc[0], .001f)
                assertEquals(midpoint.y, doc[1], .001f)
            }
            verify()
            view.rotate(clockwise = true)
            view.mirror()
            view.pan(5f, -15f)
            verify()
        }
    }

    @Test fun identityCameraFrameStaysVisibleWhenTheCanvasFitsAllFourWindowEdges() {
        state.appearance.canvasDisplay = state.appearance.canvasDisplay.copy(fitToEdges = true)
        state.animation.timeline = RasterTimeline(
            24, 0, 0, 0, listOf(RasterTrack(0, listOf(RasterKeyframe(0, "frame")))), camera = listOf(CameraKey(0)),
        )
        ImageComposeScene(512, 320, Density(1f)) {
            StudioCanvas(state, input, { drawDisplayTiles(tiles, it) })
        }.withScene { scene ->
            val pixels = scene.pixelSampler()
            val frame = pixels()
            state.animation.cameraEnabled = false
            val plain = pixels()
            assertTrue((0..8).any { x -> frame[x, 160] != plain[x, 160] })
            assertTrue((0..8).any { y -> frame[256, y] != plain[256, y] })
            assertEquals(plain[256, 160], frame[256, 160])
        }
    }
}
