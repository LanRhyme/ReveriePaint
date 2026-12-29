// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.scene.ComposeScenePointer
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.studio.LocalTabletPressureSource
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TabletPressureSource
import java.awt.EventQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Real Compose pointer dispatch, scratchpad filtering, JNI rasterization and published Skia pixels. */
class DesktopTabletScratchpadTest {
    private val width = 192
    private val height = 64
    private val state = StudioState().apply {
        smoothing = BrushSmoothing(BrushSmoothing.OFF)
        diameter = 32f
    }
    private val xs = floatArrayOf(24f, 72f, 120f, 168f)

    private class Source : TabletPressureSource {
        var sample: Float? = null
        var users = 0
        val reads = mutableListOf<Float>()
        override fun acquire() { users++ }
        override fun release() { users-- }
        override fun pressure(event: PointerEvent): Float? {
            assertEquals(1, users)
            reads += event.changes.single().position.x
            return sample
        }
    }

    private fun stroke(
        type: PointerType, expected: FloatArray, packets: List<Float?>? = null, resetCurveAfterDown: Boolean = false,
    ) {
        val source = packets?.let { Source() }
        val engine = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(1)
        var failure: Throwable? = null
        lateinit var pad: DesktopScratchpad
        val nativePressure = floatArrayOf(.25f, .375f, .5f, .75f)
        pad = DesktopScratchpad(
            state, engine, publish = { update ->
                EventQueue.invokeLater {
                    update()
                    if (pad.canUndo || failure != null) finished.countDown()
                }
            },
            preparePreset = { _, _ -> false }, surfaces = DesktopRasterSurface(null), tipMask = { null },
            report = { failure = it },
        )
        try {
            assertTrue(engine.submit<Boolean> { Core.newDocument(width, height, 0) }.get())
            EventQueue.invokeAndWait {
                val scene = ImageComposeScene(width, height) {
                    CompositionLocalProvider(LocalTabletPressureSource provides source) {
                        DesktopScratchpadCanvas(pad, Color.Red, Modifier.fillMaxSize())
                    }
                }
                try {
                    scene.render(0L).close()
                    for (i in 0..xs.size) {
                        val pressed = i < xs.size
                        val event = when {
                            !pressed -> PointerEventType.Release
                            i == 0 -> PointerEventType.Press
                            else -> PointerEventType.Move
                        }
                        val point = ComposeScenePointer(
                            PointerId(1), Offset(xs.getOrElse(i) { xs.last() }, 32f), pressed, type,
                            pressure = nativePressure.getOrElse(i) { 0f },
                        )
                        source?.sample = packets?.getOrNull(i)
                        scene.sendPointerEvent(
                            event, listOf(point), timeMillis = 16L * (i + 1),
                            buttons = PointerButtons(isPrimaryPressed = pressed),
                            button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                        )
                        assertEquals(pressed, pad.drawing)
                        if (i == 0 && resetCurveAfterDown) state.pressureCurve.select(0)
                    }
                } finally {
                    scene.close()
                }
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS), "Scratchpad frame did not arrive")
            assertNull(failure)
            if (source != null) {
                assertEquals(0, source.users)
                assertEquals(if (type == PointerType.Mouse) xs.toList() else emptyList(), source.reads)
            }
            val reference = engine.submit<IntArray> {
                assertFalse(Core.info().canUndo)
                assertTrue(Core.beginStroke(xs[0], 32f, expected[0], Color.Red.toArgb(), 32f, Core.ROUND))
                val moves = FloatArray((xs.size - 1) * 3)
                for (i in 1 until xs.size) {
                    moves[(i - 1) * 3] = xs[i]
                    moves[(i - 1) * 3 + 1] = 32f
                    moves[(i - 1) * 3 + 2] = expected[i]
                }
                assertTrue(Core.moveStroke(moves, xs.size - 1))
                assertTrue(Core.endStroke())
                val pixels = IntArray(width * height)
                assertTrue(Core.render(pixels))
                IntArray(pixels.size) { pixels[it] ushr 24 }
            }.get()
            EventQueue.invokeAndWait {
                val pixels = assertNotNull(pad.image).toPixelMap()
                val alpha = IntArray(reference.size) { pixels[it % width, it / width].toArgb() ushr 24 }
                assertContentEquals(reference, alpha)
            }
        } finally {
            EventQueue.invokeAndWait { pad.dispose() }
            engine.execute { Core.closeDocument() }
            engine.shutdown()
            assertTrue(engine.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test fun handDrawnCurveAppliesExactlyOnceAndMissingPacketsHoldTheLastPressureThroughTheTail() {
        state.pressureCurve.edit(listOf(Offset.Zero, Offset(.25f, .5f), Offset(.75f, .875f), Offset(1f, 1f)))
        stroke(
            PointerType.Mouse, floatArrayOf(.5f, .5f, .875f, .875f), listOf(.25f, null, .75f, Float.NaN),
            resetCurveAfterDown = true,
        )
    }

    @Test fun mouseWithoutDriverRetainsFullPressure() {
        stroke(PointerType.Mouse, FloatArray(4) { 1f })
    }

    @Test fun nativePenAndTouchRespectTheirOwnSamplesWithoutPollingTheMouseSource() {
        for (type in listOf(PointerType.Stylus, PointerType.Touch)) {
            stroke(type, floatArrayOf(.25f, .375f, .5f, .75f), List(4) { .9f })
        }
    }
}
