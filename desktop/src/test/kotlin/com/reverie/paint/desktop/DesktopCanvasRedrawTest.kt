// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.awt.Canvas
import java.awt.EventQueue
import java.awt.event.MouseEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopCanvasRedrawTest {
    @Test fun exitingSchedulesOnePresentationAndReturningOrClosingCancelsIt() {
        val surface = Canvas()
        fun listener(redraw: () -> Unit) = CanvasRedraw { redraw() }.apply { attach(surface) }
        val entered = event(surface, MouseEvent.MOUSE_ENTERED)
        val exited = event(surface, MouseEvent.MOUSE_EXITED)
        val delivered = CountDownLatch(1)
        val calls = mutableListOf<String>()
        lateinit var returning: CanvasRedraw
        lateinit var leaving: CanvasRedraw
        EventQueue.invokeAndWait {
            returning = listener { calls += "returned" }
            returning.mouseExited(exited)
            returning.mouseEntered(entered)

            listener { calls += "disposed" }.use { it.mouseExited(exited) }
            leaving = listener {
                calls += if (EventQueue.isDispatchThread()) "exit" else "wrong thread"
                delivered.countDown()
            }
            leaving.mouseExited(exited)
            leaving.mouseExited(exited)
            assertTrue(calls.isEmpty())
            assertEquals(2, surface.mouseListeners.size)
        }
        try {
            assertTrue(delivered.await(5, TimeUnit.SECONDS))
        } finally {
            EventQueue.invokeAndWait {
                returning.close()
                leaving.close()
            }
        }
        assertTrue(surface.mouseListeners.isEmpty())
        assertEquals(listOf("exit"), calls)
    }

    @Test fun shortcutsRefreshOnlyWhileAttachedAndCanResumeAfterReturningToTheCanvas() {
        val canvas = Canvas()
        val delivered = CountDownLatch(2)
        val redraw = CanvasRedraw { if (it === canvas) delivered.countDown() }
        EventQueue.invokeAndWait {
            redraw.attach(canvas)
            redraw.shortcutHandled()
            redraw.close()
            redraw.shortcutHandled()
            assertTrue(canvas.mouseListeners.isEmpty())
            redraw.attach(canvas)
            redraw.shortcutHandled()
        }
        try {
            assertTrue(delivered.await(5, TimeUnit.SECONDS))
        } finally {
            EventQueue.invokeAndWait { redraw.close() }
        }
    }

    private fun event(source: Canvas, id: Int) =
        MouseEvent(source, id, 0L, 0, 0, 0, 0, 0, 0, false, MouseEvent.NOBUTTON)
}
