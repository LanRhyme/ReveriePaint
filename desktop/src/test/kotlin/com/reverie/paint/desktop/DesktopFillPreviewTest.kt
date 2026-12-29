// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.FillOptions
import java.util.concurrent.Executor
import kotlin.test.*

class DesktopFillPreviewTest {
    private val tasks = ArrayDeque<Runnable>()
    private val engine = Executor { tasks.addLast(it) }
    private val ink = 0xffc05030.toInt()
    private val original = IntArray(12 * 8) { if (it % 12 < 6) 0xff101010.toInt() else 0xff303030.toInt() }
    private val options = FillOptions(tolerance = 1, sampleLayers = LayerSampling.CURRENT)
    private var previews = 0

    @BeforeTest fun open() {
        assertTrue(Core.replaceDocument(12, 8, listOf(LayerInfo(0, "Paint", true, 255)), arrayOf(original), 0))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun press() = DesktopFill(engine, 2, 3, ink, options, null) { previews++ }
    private fun pixels() = IntArray(original.size).also { assertTrue(Core.render(it)) }

    @Test fun tapOnlyFillsOnReleaseAndCancelledTapNeverSchedulesAPreview() {
        val before = Core.info()
        assertTrue(press().finish(true, 1).invoke())
        assertEquals(before, Core.info())
        val tap = press()
        assertTrue(tasks.isEmpty())
        assertContentEquals(original, pixels())
        assertTrue(tap.finish(false, 1).invoke())
        assertEquals(0, previews)
        val filled = pixels()
        assertEquals(ink, filled.first())
        assertEquals(original.last(), filled.last())
        assertEquals(before.undoCount + 1, Core.info().undoCount)
        assertTrue(Core.undo())
        assertContentEquals(original, pixels())
    }

    @Test fun firstMovePreviewsUnchangedToleranceAndCancellationDropsQueuedUpdates() {
        val before = Core.info()
        val fill = press()
        fill.update(options.tolerance)
        tasks.removeFirst().run()
        assertEquals(1, previews)
        assertEquals(ink, pixels().first())
        assertEquals(original.last(), pixels().last())
        fill.update(50)
        fill.update(100)
        assertEquals(1, tasks.size)
        val cancel = fill.finish(true, 100)
        tasks.removeFirst().run()
        assertTrue(cancel())
        assertEquals(1, previews)
        assertContentEquals(original, pixels())
        assertEquals(before, Core.info())
    }
}
