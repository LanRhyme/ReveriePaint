// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.studio.CanvasArea
import com.reverie.paint.studio.FillOptions
import com.reverie.paint.studio.SelectionOptions
import java.util.concurrent.Executor

/**
 * One captured pointer. The UI may get many tolerance changes during one flood search.
 * Enqueue at most one additional search and always apply the last value before committing.
 * Only the engine executor touches the native preview or its baseline.
 */
internal abstract class DesktopTolerancePreview(private val engine: Executor, initial: Int) : Runnable {
    protected abstract fun begin(value: Int): Boolean
    protected abstract fun change(value: Int): Boolean
    protected abstract fun preview()
    protected abstract fun commit(): Boolean
    protected abstract fun cancelPreview(): Boolean

    @Volatile private var tolerance = initial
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
            preview()
        } catch (error: Exception) {
            failure = error
        } catch (error: LinkageError) {
            failure = error
        }
    }

    private fun apply(request: Int): Boolean {
        val ok = when (applied) {
            request -> true
            0 -> begin(request)
            else -> change(request)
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
                    committed = apply(finalTolerance) && commit()
                }
                cancel || committed
            } finally {
                if (!committed && applied != 0) check(cancelPreview())
            }
        }
    }
}

internal class DesktopColorSelection(
    engine: Executor,
    private val x: Int,
    private val y: Int,
    private val similar: Boolean,
    private val options: SelectionOptions,
    private val mode: Int,
    private val publish: (CanvasArea?) -> Unit,
) : DesktopTolerancePreview(engine, initial = 0) {
    // Zero is outside 1..100 so the first drag sample schedules a preview even at the original tolerance.
    override fun begin(value: Int) = with(options) {
        Core.beginSelectionPreview(similar, x, y, value, sampleLayers, expand, feather, closeGap, smooth, mode)
    }

    override fun change(value: Int) = Core.updateSelectionPreview(value)
    override fun commit() = Core.commitSelectionPreview()
    override fun cancelPreview() = Core.cancelSelectionPreview()
    override fun preview() {
        publish(Core.displayedSelection()?.let { CanvasArea(it.x, it.y, it.width, it.height, it.shape) })
    }
}

internal class DesktopFill(
    engine: Executor,
    private val x: Int,
    private val y: Int,
    private val color: Int,
    private val options: FillOptions,
    private val pattern: ImageBitmap?,
    private val render: () -> Unit,
) : DesktopTolerancePreview(engine, options.tolerance) {
    override fun begin(value: Int) = with(options) {
        // Only the engine thread reads a pattern, once per gesture. A solid fill uses foreground and normal.
        val pixels = pattern?.let { IntArray(it.width * it.height).also { data -> it.readPixels(data) } }
        val blend = when {
            pattern == null -> "normal"
            composite == "difference" -> "diff"
            else -> composite
        }
        Core.beginFillPreview(
            x, y, color, value, sampleLayers, expand, feather, closeGap, opacity.toFloat(), blend,
            pixels, pattern?.width ?: 0, pattern?.height ?: 0,
        )
    }

    override fun change(value: Int) = Core.updateFillPreview(value)
    override fun commit() = Core.commitFillPreview()
    override fun cancelPreview() = Core.cancelFillPreview()
    override fun preview() = render()
}
