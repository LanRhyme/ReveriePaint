// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.MixingFrame
import java.awt.EventQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class DesktopMixingTest {
    private val rgba = ByteArray(384 * 256 * 4)

    private fun command(
        kind: Int, x: Float = 64f, y: Float = 64f, rgb: Int = 0, pigment: Boolean = true,
    ) = floatArrayOf(kind.toFloat(), x, y, 18f, rgb.toFloat(), if (pigment) 1f else 0f)

    private val finish = command(4)
    private val clear = command(6)
    private val pick = command(9)
    private val yellow = command(1, rgb = 0xFFFF00)

    private fun runBatch(batch: FloatArray): Long {
        val response = Core.processMixingPalette(batch, batch.size / 6, rgba)
        assertTrue(response >= 0)
        return response
    }

    @AfterTest fun release() {
        runBatch(clear)
        Core.closeDocument()
    }

    @Test fun realPigmentsAndLinearMixingHaveIndependentUndoFromTheDocument() {
        assertTrue(Core.newDocument(5, 3))
        val before = Core.info()
        val blue = command(1, rgb = 0x0000FF)
        val yellowInk = runBatch(clear + yellow + finish + pick)
        assertEquals(0xFFFFFF00.toInt(), yellowInk.toInt())
        assertEquals(1, (yellowInk ushr 32).toInt())
        val painted = runBatch(blue + finish + pick)
        assertEquals(0xFF106964.toInt(), painted.toInt())
        val undo = runBatch(command(7) + pick)
        assertEquals(yellowInk.toInt(), undo.toInt())
        assertEquals(3, (undo ushr 32).toInt())
        assertEquals(painted.toInt(), runBatch(command(8) + pick).toInt())
        assertEquals(0, runBatch(clear + pick).toInt())
        assertEquals(painted.toInt(), runBatch(command(7) + pick).toInt())
        val normal = command(1, rgb = 0x0000FF, pigment = false)
        val neutral = runBatch(clear + yellow + finish + normal + finish + pick).toInt()
        assertEquals(0xFF808080.toInt(), neutral)
        assertEquals(before, Core.info())
        assertFalse(Core.undo())
        Core.closeDocument()
        assertEquals(neutral, runBatch(pick).toInt())
    }

    @Test fun blendingPicksUpPaintAndCancellationDropsOnlyThePreview() {
        runBatch(clear + yellow + finish)
        val blend = command(2, rgb = 0x0000FF)
        val drag = command(3, x = 148f)
        val sample = command(9, x = 140f)
        val preview = runBatch(blend + drag + sample).toInt()
        assertEquals(0xFFFF00, preview and 0xFFFFFF)
        assertEquals(0, runBatch(command(5) + sample).toInt())
        assertEquals(0xFFFFFF00.toInt(), runBatch(pick).toInt())
        assertNotEquals(0, runBatch(blend + drag + command(4, x = 148f) + sample).toInt())
        assertEquals(0, runBatch(command(9, x = -1f)).toInt())
    }

    @Test fun malformedOrUndersizedBatchesCannotApplyEvenTheValidPrefix() {
        val original = runBatch(clear + yellow + finish + pick)
        for ((index, invalid) in listOf(0 to 10f, 0 to 1.5f, 1 to Float.NaN, 4 to 16777216f, 5 to 2f)) {
            val bad = pick.copyOf()
            bad[index] = invalid
            assertEquals(-1L, Core.processMixingPalette(clear + bad, 2, rgba))
        }
        assertEquals(-1L, Core.processMixingPalette(clear, -1, rgba))
        assertEquals(-1L, Core.processMixingPalette(clear, 2, rgba))
        assertEquals(-1L, Core.processMixingPalette(FloatArray(257 * 6), 257, rgba))
        assertEquals(-1L, Core.processMixingPalette(clear, 1, ByteArray(rgba.size - 1)))
        assertEquals(original, runBatch(pick))
    }

    @Test fun serialTransfersPreserveRedBlueOrderAndDoNotOverwritePublishedImages() {
        val engine = Executors.newSingleThreadScheduledExecutor()
        val errors = mutableListOf<Throwable>()
        val bridge = DesktopMixing(engine, { EventQueue.invokeLater(it) }) { errors += it }
        fun render(commands: FloatArray): MixingFrame? {
            val result = CompletableFuture<MixingFrame?>()
            EventQueue.invokeAndWait {
                bridge.submit(commands, commands.size / 6) {
                    if (EventQueue.isDispatchThread()) result.complete(it)
                    else result.completeExceptionally(AssertionError("Frame did not return on the event thread"))
                }
            }
            return result.get(5, TimeUnit.SECONDS)
        }
        try {
            val first = assertNotNull(render(clear + yellow + finish + pick))
            val second = assertNotNull(render(clear + command(1, rgb = 0x0000FF) + finish + pick))
            assertEquals(0xFF0000FF.toInt(), second.image.toPixelMap()[64, 64].toArgb())
            assertEquals(0xFFFFFF00.toInt(), first.image.toPixelMap()[64, 64].toArgb())
            assertEquals(0, first.image.toPixelMap()[0, 0].toArgb())
            assertEquals(0xFFFFFF00.toInt(), first.picked)
            assertTrue(errors.isEmpty())
            assertNull(render(command(255)))
            assertIs<IllegalStateException>(errors.single())
            assertEquals(second.picked, assertNotNull(render(pick)).picked)
        } finally {
            engine.shutdownNow()
            assertTrue(engine.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
