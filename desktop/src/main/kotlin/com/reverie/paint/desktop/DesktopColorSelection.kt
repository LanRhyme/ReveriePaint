// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.SelectionOptions
import java.util.concurrent.Executor

/**
 * One captured pointer. The UI may get many tolerance changes during one flood search.
 * Enqueue at most one additional search and always apply the last value before committing.
 * Only the engine executor touches the native preview or its baseline.
 */
internal class DesktopColorSelection(
    private val engine: Executor,
    private val x: Int,
    private val y: Int,
    private val similar: Boolean,
    private val options: SelectionOptions,
    private val mode: Int,
    private val preview: (CanvasArea?) -> Unit,
) : Runnable {
    @Volatile private var tolerance = options.tolerance
    @Volatile private var finished = false
    @Volatile private var queued = false
    private var applied = 0
    private var failure: Throwable? = null

    fun start() {
        queued = true
        engine.execute(this)
    }

    fun update(value: Int) {
        if (value == tolerance || finished) return
        tolerance = value
        if (!queued) start()
    }

    override fun run() {
        queued = false
        if (finished || failure != null) return
        val request = tolerance
        try {
            if (applied == request || !apply(request) || finished || request != tolerance) return
            preview(Core.displayedSelection()?.let { CanvasArea(it.x, it.y, it.width, it.height, it.shape) })
        } catch (error: Exception) {
            failure = error
        } catch (error: LinkageError) {
            failure = error
        }
    }

    private fun apply(request: Int): Boolean {
        val ok = when (applied) {
            request -> true
            0 -> with(options) {
                Core.beginSelectionPreview(similar, x, y, request, sampleLayers, expand, feather, closeGap, smooth, mode)
            }
            else -> Core.updateSelectionPreview(request)
        }
        if (ok) applied = request
        return ok
    }

    /** Called on the UI thread. The returned transaction runs behind any outstanding preview. */
    fun finish(cancel: Boolean, finalTolerance: Int): () -> Boolean {
        finished = true
        return {
            var committed = false
            try {
                if (!cancel) {
                    failure?.let { throw it }
                    committed = apply(finalTolerance) && Core.commitSelectionPreview()
                }
                cancel || committed
            } finally {
                if (!committed && applied != 0) check(Core.cancelSelectionPreview())
            }
        }
    }
}
