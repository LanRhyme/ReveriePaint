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
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.studio.LocalTabletPressureSource
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TabletPressureSource
import com.reverie.paint.studio.StudioTool
import com.reverie.paint.studio.chooseStamp
import java.awt.EventQueue
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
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

    private val nativePressure = floatArrayOf(.25f, .375f, .5f, .75f)

    private class Source : TabletPressureSource {
        var sample: Float? = null
        var eraser = false
        override fun matchedEraser() = eraser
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
        erase: Boolean = false,
    ) = compareStroke(type, packets, resetCurveAfterDown, erase = erase) {
        assertTrue(Core.beginStroke(xs[0], 32f, expected[0], Color.Red.toArgb(), 32f, Core.ROUND))
        val moves = FloatArray((xs.size - 1) * 3)
        for (i in 1 until xs.size) {
            moves[(i - 1) * 3] = xs[i]
            moves[(i - 1) * 3 + 1] = 32f
            moves[(i - 1) * 3 + 2] = expected[i]
        }
        assertTrue(Core.moveStroke(moves, xs.size - 1))
        assertTrue(Core.endStroke())
        if (erase) {
            assertTrue(Core.beginStroke(xs[1], 32f, 1f, Color.Red.toArgb(), 18f, Core.ERASER))
            assertTrue(Core.endStroke())
        }
        val pixels = IntArray(width * height)
        assertTrue(Core.render(pixels))
        if (erase) {
            assertEquals(0, pixels[32 * width + xs[1].toInt()] ushr 24)
            assertEquals(255, pixels[32 * width + xs[2].toInt()] ushr 24)
        }
        IntArray(pixels.size) { pixels[it] ushr 24 }
    }

    private fun compareStroke(
        type: PointerType,
        packets: List<Float?>? = null,
        resetCurveAfterDown: Boolean = false,
        mask: (String) -> ByteArray? = { null },
        erase: Boolean = false,
        expectedAlpha: () -> IntArray,
    ) {
        val source = packets?.let { Source() }
        val engine = Executors.newSingleThreadScheduledExecutor()
        val finished = CountDownLatch(if (erase) 2 else 1)
        var failure: Throwable? = null
        lateinit var pad: DesktopScratchpad
        pad = DesktopScratchpad(
            state, engine, publish = { update ->
                EventQueue.invokeLater {
                    update()
                    if (pad.canUndo || failure != null) finished.countDown()
                    if (failure != null) finished.countDown()
                }
            },
            preparePreset = { _, _ -> false }, surfaces = DesktopRasterSurface(null), tipMask = mask,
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
                        source?.sample = packets.getOrNull(i)
                        scene.sendPointerEvent(
                            event, listOf(point), timeMillis = 16L * (i + 1),
                            buttons = PointerButtons(isPrimaryPressed = pressed),
                            button = if (event == PointerEventType.Move) null else PointerButton.Primary,
                        )
                        assertEquals(pressed, pad.drawing)
                        if (i == 0 && resetCurveAfterDown) state.pressureCurve.select(0)
                    }
                    if (erase) {
                        source?.eraser = true
                        source?.sample = 1f
                        for (pressed in listOf(true, false)) {
                            scene.sendPointerEvent(
                                if (pressed) PointerEventType.Press else PointerEventType.Release,
                                Offset(xs[1], 32f), timeMillis = if (pressed) 500L else 518L, type = type,
                                buttons = PointerButtons(isPrimaryPressed = pressed), button = PointerButton.Primary,
                            )
                        }
                        assertEquals(StudioTool.Brush, state.tool)
                        assertFalse(pad.drawing)
                    }
                } finally {
                    scene.close()
                }
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS), "Scratchpad frame did not arrive")
            assertNull(failure)
            if (source != null) {
                assertEquals(0, source.users)
                val positions = if (erase) xs.toList() + xs[1] else xs.toList()
                assertEquals(if (type == PointerType.Mouse) positions else emptyList(), source.reads)
            }
            val reference = engine.submit<IntArray> {
                assertFalse(Core.info().canUndo)
                expectedAlpha()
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

    @Test fun physicalEraserTipRemovesInkWithItsOwnDiameterOnTheScratchpadOnly() {
        state.eraser.diameter = 18f
        stroke(PointerType.Mouse, FloatArray(4) { 1f }, List(4) { 1f }, erase = true)
    }

    @Test fun mouseWithoutDriverRetainsFullPressure() {
        stroke(PointerType.Mouse, FloatArray(4) { 1f })
    }

    @Test fun nativePenAndTouchRespectTheirOwnSamplesWithoutPollingTheMouseSource() {
        for (type in listOf(PointerType.Stylus, PointerType.Touch)) {
            stroke(type, floatArrayOf(.25f, .375f, .5f, .75f), List(4) { .9f })
        }
    }

    @Test fun importedPressureRoundnessReachesTheCanvasAndMatchesScratchpadAfterRestart() {
        val home = createTempDirectory("abr-ribbon-").toFile()
        try {
            val abr = home.resolve("Ribbon.abr").apply { writeBytes(DesktopAbrFixture.modern(DesktopAbrFixture.ribbon())) }
            val batch = readAbrStamps(listOf(abr), emptyList()).batch
            val prefs = DesktopPreferences(home)
            val brush = StudioState().apply { smoothing = BrushSmoothing(BrushSmoothing.OFF) }
            assertNotNull(prefs.stampStore.commitImport(emptyList(), batch))(brush.stamps)
            brush.chooseStamp(brush.stamps.selectedId)
            prefs.save(brush)
            val reference = drawOnCanvas(home, brush, prefs.stampStore)
            fun thickness(x: Int) = (0 until height).count { reference[it * width + x] > 0 }
            val widths = xs.map { thickness(it.toInt()) }
            assertTrue(widths.first() in 5..16, "Nib widths $widths for ${brush.stamps.current?.preset}")
            assertTrue(widths.last() > widths.first() + 6, "Nib widths $widths")

            val reopened = DesktopPreferences(home)
            reopened.restore(state)
            assertEquals("Ribbon", state.stamps.current?.name)
            compareStroke(PointerType.Stylus, mask = reopened.stampStore::mask) { reference }
        } finally {
            home.deleteRecursively()
        }
    }

    private fun drawOnCanvas(home: File, brush: StudioState, store: DesktopStampStore): IntArray {
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(
                brush, "Paint", "Paper", "Copy", recovery = RecoveryStore(home.resolve("recovery")),
                tipMask = store::mask,
            )
            session.create(width, height, transparent = true)
        }
        try {
            brush.awaitDocumentIo()
            EventQueue.invokeAndWait {
                brush.color = Color.Red
                session.down(xs[0], 32f, nativePressure[0], StudioTool.Brush, 16L, 1f, true)
                for (i in 1 until xs.size) session.move(xs[i], 32f, nativePressure[i], 16L * (i + 1), true)
                session.up()
                if (!brush.busy) session.settled {}
            }
            brush.awaitDocumentIo()
            assertNull(session.error)
            val pixels = session.frame.single().bitmap.toPixelMap()
            return IntArray(width * height) { pixels[it % width, it / width].toArgb() ushr 24 }
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        }
    }
}
