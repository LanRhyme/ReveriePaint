// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioTool
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** Keep the foreground unchanged until release. A drag queues at most one more sample on the engine thread. */
internal class DesktopPicker(
    private val engine: Executor,
    private val display: DesktopTiles,
    private val source: Int,
    private val document: StudioDocument,
    val origin: StudioTool,
    val target: StudioTool?,
    val held: Boolean = false,
    private val preview: (DesktopPicker, Int) -> Unit,
) : Runnable {
    private val queued = AtomicBoolean()
    @Volatile private var pixel = -1
    @Volatile private var finished = false
    private var failure: Throwable? = null

    fun move(x: Float, y: Float) {
        val next = if (x < 0 || y < 0 || x >= document.width || y >= document.height) -1
        else y.toInt() * document.width + x.toInt()
        if (pixel == next || finished) return
        pixel = next
        if (queued.compareAndSet(false, true)) engine.execute(this)
    }

    fun finish() {
        finished = true
    }

    override fun run() {
        queued.set(false)
        if (finished || failure != null) return
        try {
            val request = pixel
            val value = sample(request)
            if (!finished && pixel == request) preview(this, value)
        } catch (error: Exception) {
            failure = error
        } catch (error: LinkageError) {
            failure = error
        }
    }

    fun sample(): Int {
        failure?.let { throw it }
        return sample(pixel)
    }

    private fun sample(location: Int): Int {
        if (location < 0) return 0
        val x = location % document.width
        val y = location / document.width
        // The display's solo and onion-skin modes exclude neighboring frames from picking.
        return if (source == LayerSampling.ALL) display.pick(x, y) else Core.pickColor(x, y, source)
    }
}
