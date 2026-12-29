// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.desktop.files.RecoveryStore
import com.reverie.paint.studio.BrushTip
import com.reverie.paint.studio.Command
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTool
import java.awt.EventQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopTipEraseTest {
    private fun DesktopSession.patchAfter(action: DesktopSession.() -> Unit): IntArray {
        val idle = CountDownLatch(1)
        EventQueue.invokeAndWait {
            action()
            settled { idle.countDown() }
        }
        assertTrue(idle.await(20, TimeUnit.SECONDS), "Canvas did not settle: $error")
        assertNull(error)
        val pixels = frame.single().bitmap.toPixelMap()
        return IntArray(36 * 36) { pixels[46 + it % 36, 46 + it / 36].toArgb() }
    }

    private fun DesktopSession.dab(tip: BrushTip, flow: Float) {
        state.tip = tip
        state.diameter = 32f
        state.opacity = .75f
        state.brushFlow = flow
        state.color = Color.Blue
        down(64f, 64f, .9f, StudioTool.Brush)
        up()
    }

    private fun DesktopSession.checkCoverage(flow: Float) {
        // Pigment mixes with existing color, so measure its coverage on a transparent layer.
        val pigment = patchAfter { dab(BrushTip.Pigment, flow) }
        patchAfter { command(Command.Undo) }
        val base = patchAfter {
            state.tip = BrushTip.Round
            state.diameter = 64f
            state.opacity = 1f
            state.brushFlow = 1f
            state.color = Color.Red
            down(64f, 64f, 1f, StudioTool.Brush)
            up()
        }
        assertTrue(base.all { it == Color.Red.toArgb() })
        val paintedTips = mutableSetOf<List<Int>>()
        for (tip in BrushTip.entries.filterNot { it == BrushTip.Krita }) {
            val label = "$tip at flow $flow"
            val erased = patchAfter {
                state.toggleBrushEraseMode()
                dab(tip, flow)
                state.toggleBrushEraseMode()
            }
            assertTrue(erased.any { it ushr 24 in 1..254 }, label)
            assertTrue(erased.all { it and 0xffffff == 0xff0000 }, label)
            assertContentEquals(base, patchAfter { command(Command.Undo) }, label)
            // Undo also restores the revision used to seed spray droplets. Blue over opaque
            // red gives the exact coverage in the blue channel for ordinary source-over tips.
            val painted = patchAfter { dab(tip, flow) }
            assertTrue(painted.all { it ushr 24 == 255 }, label)
            assertTrue(painted.any { it != Color.Red.toArgb() }, label)
            assertTrue(paintedTips.add(painted.toList()), "Reused another tip's paint result for $label")
            val coverage = IntArray(painted.size) {
                if (tip == BrushTip.Pigment) pigment[it] ushr 24 else painted[it] and 255
            }
            assertContentEquals(coverage, IntArray(erased.size) { 255 - (erased[it] ushr 24) }, label)
            assertContentEquals(base, patchAfter { command(Command.Undo) }, label)
        }
        assertTrue(patchAfter { command(Command.Undo) }.all { it == 0 })
    }

    @Test
    fun eraseModeRetainsEachBuiltinTipAtFullAndReducedFlowAndUndoRestoresPainting() {
        val directory = createTempDirectory("tip-erase-").toFile()
        val ready = CountDownLatch(1)
        lateinit var session: DesktopSession
        EventQueue.invokeAndWait {
            session = DesktopSession(StudioState(), "Layer", "Paper", "Copy", recovery = RecoveryStore(directory))
        }
        try {
            EventQueue.invokeAndWait { session.create(128, 128, transparent = true) { ready.countDown() } }
            assertTrue(ready.await(20, TimeUnit.SECONDS), "Canvas did not open: ${session.error}")
            session.checkCoverage(1f)
            session.checkCoverage(.5f)
        } finally {
            EventQueue.invokeAndWait { session.close() }
            assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
            directory.deleteRecursively()
        }
    }
}
