// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.workspace.DockItem
import kotlin.test.*

class StudioCanvasDoubleTapTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, listOf(StudioLayer(1L, "Ink", true, false, 255)), 0, false, false, false)
    }
    private val view get() = state.viewport
    private var downs = 0
    private var ups = 0
    private var undos = 0
    private var held: (() -> Unit)? = null
    private var delayed = false
    private var anchor: Offset? = null
    private var sample: Offset? = null
    private val input = object : CanvasInput {
        override fun down(
            x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
            density: Float, isStylus: Boolean, tilt: PenTilt,
        ) { downs++ }
        override fun move(
            x: Float, y: Float, pressure: Float, time: Long,
            isStylus: Boolean, tilt: PenTilt,
        ) {}
        override fun up() { ups++ }
        override fun cancel() {}
        override fun upForDoubleTap(): CanvasTap {
            up()
            return CanvasTap {
                undos++
                if (delayed) held = it else it()
            }
        }
        override fun selectLayerAtPoint(anchor: Offset, x: Float, y: Float) {
            this@StudioCanvasDoubleTapTest.anchor = anchor
            sample = Offset(x, y)
        }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(900, 700, Density(1f)) {
            StudioCanvas(state, input, {}, Modifier.padding(start = 40.dp, top = 20.dp))
        }
        try {
            scene.render(0L).close()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.tap(
        start: Long, x: Int = 430, duration: Long = 50, dx: Int = 0, type: PointerType = PointerType.Touch,
    ) {
        fun pointer(down: Boolean) = ComposeScenePointer(
            PointerId(start), Offset((if (down) x else x + dx).toFloat(), 340f), down, type,
        )
        sendPointerEvent(PointerEventType.Press, listOf(pointer(true)), timeMillis = start)
        sendPointerEvent(PointerEventType.Release, listOf(pointer(false)), timeMillis = start + duration)
    }

    @Test fun transformedTapUsesSecondDownAndWindowOriginEvenIfWorkerRespondsAfterLift() = scene {
        view.mirror()
        view.rotateQuarter(true)
        view.pan(35f, -23f)
        val doc = FloatArray(2)
        view.screenToDoc(403f, 320f, doc)
        delayed = true
        tap(10)
        assertEquals(1, ups)
        tap(150, 443, dx = 9)
        assertFalse(state.keyboard.contact)
        assertEquals(1, downs)
        assertEquals(1, ups)
        assertEquals(1, undos)
        assertNull(anchor)
        view.reset()
        assertNotNull(held).invoke()
        assertEquals(Offset(443f, 340f), anchor)
        assertEquals(Offset(doc[0], doc[1]), sample)
    }

    @Test fun tapsOutsideTheTimeAndDistanceLimitsRemainIndependentStrokes() = scene {
        tap(10)
        tap(99) // 39 ms
        tap(500) // 351 ms
        tap(630, 466) // exactly 36 dp
        tap(1200, duration = 320)
        tap(1650, dx = 16)
        tap(1800)
        assertEquals(7, downs)
        assertEquals(7, ups)
        assertEquals(0, undos)
        assertNull(anchor)
    }

    @Test fun inclusiveTimeLimitsAndDisabledLongPress() = scene {
        state.sampling.longPressAction = CanvasLongPress.None
        tap(10, duration = 319, dx = 15)
        tap(369, 465)
        tap(800)
        tap(1200)
        assertEquals(2, ups)
        assertEquals(2, undos)
    }

    @Test fun disabledBindingPenInputAndFocusLossNeverRollBackInk() = scene {
        state.sampling.doubleTapAction = CanvasDoubleTap.None
        tap(10)
        tap(150)
        state.sampling.doubleTapAction = CanvasDoubleTap.SelectLayer
        tap(300, type = PointerType.Stylus)
        tap(450, type = PointerType.Stylus)
        tap(600)
        state.cancelShortcutInput()
        tap(750)
        assertEquals(6, downs)
        assertEquals(6, ups)
        assertEquals(0, undos)
    }

    @Test fun escapeAndNewStrokeInvalidateDelayedResponse() = scene {
        delayed = true
        tap(10)
        tap(150)
        state.cancelShortcutDrag()
        assertNotNull(held).invoke()
        assertNull(anchor)
        held = null
        tap(600)
        tap(750)
        tap(900)
        assertNotNull(held).invoke()
        assertNull(anchor)
    }

    @Test fun mappedCommandsRespectMirrorAndTheColorPanel() = scene {
        view.mirror()
        view.rotateQuarter(true)
        view.pan(30f, 35f)
        state.sampling.doubleTapAction = CanvasDoubleTap.ResetRotation
        tap(10)
        tap(150)
        assertEquals(0f, view.view.rotation)
        assertEquals(30f, view.view.panX)
        state.sampling.doubleTapAction = CanvasDoubleTap.FitCanvas
        tap(600)
        tap(750)
        assertEquals(0f, view.view.panX)
        assertTrue(view.mirrored)
        state.showPanel(DockItem.COLOR, false)
        state.sampling.doubleTapAction = CanvasDoubleTap.Eyedropper
        tap(1100)
        tap(1250)
        assertTrue(state.panelVisible(DockItem.COLOR))
        assertEquals(3, undos)
        assertNull(anchor)
    }
}
