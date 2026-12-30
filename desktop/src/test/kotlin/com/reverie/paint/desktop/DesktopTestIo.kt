// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StudioState
import java.awt.EventQueue
import java.util.concurrent.TimeUnit
import kotlin.test.fail

/** Exclusive document operations already own the busy flag and cannot enqueue settled(). */
internal fun StudioState.awaitDocumentIo() {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    while (System.nanoTime() < deadline) {
        var pending = true
        EventQueue.invokeAndWait { pending = busy }
        if (!pending) return
        Thread.sleep(5)
    }
    fail("Timed out waiting for document I/O")
}
