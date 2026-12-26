// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.studio.StudioDocument
import kotlin.test.*

class DesktopEditPreviewTest {
    private val document = StudioDocument(1600, 1100, emptyList(), -1, false, false, false)
    private val worker = ArrayDeque<Runnable>()
    private val events = ArrayDeque<() -> Unit>()
    private val rendered = mutableListOf<Int>()
    private val preview = DesktopEditPreview<Int>(document, worker::addLast, events::addLast, { throw it }) { w, h, n ->
        assertEquals(512, w)
        assertEquals(352, h)
        rendered.add(n)
        ByteArray(w * h * 4).apply {
            this[2] = n.toByte()
            this[3] = -1
        }
    }

    private fun finishFrame() {
        assertEquals(1, worker.size)
        worker.removeFirst().run()
        assertEquals(1, events.size)
        events.removeFirst().invoke()
    }

    private fun red() = (assertNotNull(preview.image).toPixelMap()[0, 0].toArgb() shr 16) and 255

    @Test fun aSlowPreviewKeepsUpdatingWhileInputIsContinuous() {
        for (value in 1..100) preview.request(value)
        finishFrame()
        assertEquals(1, red())
        assertTrue(preview.rendering)
        for (value in 101..200) preview.request(value)
        finishFrame()
        assertEquals(100, red())
        assertTrue(preview.rendering)
        preview.request(200)
        finishFrame()
        assertEquals(200, red())
        assertFalse(preview.rendering)
        assertTrue(worker.isEmpty())
        assertEquals(listOf(1, 100, 200), rendered)
    }

    @Test fun dismissDropsBothThePendingImageAndAllQueuedRequests() {
        preview.request(1)
        worker.removeFirst().run()
        preview.request(2)
        preview.close()
        events.removeFirst().invoke()
        preview.request(3)
        assertFalse(preview.rendering)
        assertNull(preview.image)
        assertTrue(worker.isEmpty())
        assertEquals(listOf(1), rendered)
    }
}
