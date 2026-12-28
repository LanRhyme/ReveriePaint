// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.core.SelectionRect
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.SelectionOptions
import java.util.concurrent.Executor
import kotlin.test.*

class DesktopColorSelectionTest {
    private val tasks = ArrayDeque<Runnable>()
    private val engine = Executor { tasks.addLast(it) }
    private val previews = mutableListOf<CanvasArea?>()
    private val options = SelectionOptions(tolerance = 1, sampleLayers = LayerSampling.CURRENT, closeGap = 0)

    @BeforeTest fun open() {
        val blue = 0xff2964ab.toInt()
        val red = 0xffee0000.toInt()
        val pixels = intArrayOf(blue, red, red + 0x1000, blue)
        assertTrue(Core.replaceDocument(4, 1, listOf(LayerInfo(0, "Paint", true, 255)), arrayOf(pixels), 0))
        assertTrue(Core.setSelection(0, 0, 1, 1))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun press(similar: Boolean) =
        DesktopColorSelection(engine, 1, 0, similar, options, mode = 0) { previews += it }

    @Test fun tapCommitsAtReleaseWithoutPublishingAndCancelledTapLeavesHistoryAlone() {
        for (similar in listOf(false, true)) {
            val before = Core.info()
            val cancelled = press(similar)
            assertTrue(cancelled.finish(true, options.tolerance).invoke())
            assertEquals(before, Core.info())

            val tap = press(similar)
            assertTrue(tasks.isEmpty())
            assertEquals(before, Core.info())
            assertTrue(tap.finish(false, options.tolerance).invoke())
            assertTrue(previews.isEmpty())
            assertEquals(SelectionRect(1, 0, 1, 1), Core.info().selection)
            assertEquals(before.undoCount + 1, Core.info().undoCount)
            assertTrue(Core.undo())
            assertEquals(before.selection, Core.info().selection)
        }
    }

    @Test fun cancellingBeforeTheWorkerRunsSuppressesTheQueuedPreview() {
        val before = Core.info()
        val drag = press(similar = false)
        drag.update(options.tolerance)
        val cancel = drag.finish(true, options.tolerance)
        tasks.removeFirst().run()
        assertTrue(cancel())
        assertTrue(previews.isEmpty())
        assertEquals(before, Core.info())
    }

    @Test fun firstDragSamplePreviewsOriginalToleranceAndCancelRestoresPreviousSelection() {
        for (similar in listOf(false, true)) {
            val before = Core.info()
            val drag = press(similar)
            assertTrue(tasks.isEmpty())
            drag.update(options.tolerance)
            drag.update(options.tolerance)
            tasks.removeFirst().run()
            assertTrue(tasks.isEmpty())
            assertEquals(CanvasArea(1, 0, 1, 1), previews.single())
            drag.update(20)
            tasks.removeFirst().run()
            assertEquals(CanvasArea(1, 0, 2, 1), previews.last())
            assertTrue(drag.finish(true, 20).invoke())
            assertEquals(before, Core.info())
            previews.clear()
        }
    }
}
