// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import kotlin.test.*

/** A new session can replace its engine worker, but Qt's application still belongs to the first one. */
class KritaRegistryTest {
    private fun nextSession(block: () -> Unit) {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(16, 16, 0))
        Core.closeDocument()

        val task = FutureTask {
            try {
                assertTrue(Core.newDocument(64, 64, 0))
                block()
            } finally {
                Core.closeDocument()
            }
        }
        thread(name = "next-engine", block = task::run)
        task.get()
    }

    @Test fun myPaintLoaderSurvivesChangingWorkers() = nextSession {
        assertNotNull(Core.loadKritaPreset("d)_Ink_pen_(mypaint).myb"))
    }

    @Test fun blurBrushStillChangesPixelsAfterChangingWorkers() = nextSession {
        val pixels = IntArray(64 * 64) { if (it % 64 < 32) -1 else 0xff000000.toInt() }
        assertTrue(Core.importLayer("Ink", pixels, 64, 64, 0, 0))
        val brush = assertNotNull(Core.loadKritaPreset("FX_blur_light.kpp"))
        assertTrue(
            Core.beginPresetStroke(32f, 12f, 1f, -1, 32f, 1f, brush[3], brush[4], false, floatArrayOf()),
        )
        assertTrue(Core.moveStroke(floatArrayOf(32f, 32f, 1f, 32f, 52f, 1f), 2))
        assertTrue(Core.endStroke())
        val actual = IntArray(pixels.size)
        assertTrue(Core.readLayer(1, actual))
        assertFalse(pixels.contentEquals(actual))
    }
}
