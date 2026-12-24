// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.R
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.Tool
import com.reverie.paint.model.VectorInkMode

// Edit tools must hit the physical pointer position even when the brush uses a delayed stabilizer.
internal fun VectorInkMode.vectorSmoothingType(brushType: Int): Int =
    if (this == VectorInkMode.DRAW) brushType else PaintViewModel.SMOOTHING_OFF

internal fun VectorInkMode.appendVectorEndpoint(activeType: Int, finishCurve: Boolean): Boolean =
    vectorSmoothingType(activeType) != PaintViewModel.SMOOTHING_STABILIZER || finishCurve

internal val PaintViewModel.currentLayerIsVector: Boolean
    get() = layers.getOrNull(currentLayerIndex)?.nodeType == LayerNodeType.VECTOR

internal fun PaintViewModel.requireRasterLayer(index: Int): Boolean {
    if (layers.getOrNull(index)?.nodeType != LayerNodeType.VECTOR) return true
    showActionToast(R.string.vector_ink_rasterize, R.drawable.ic_rasterize)
    return false
}

internal fun PaintViewModel.requireRasterLayers(): Boolean {
    if (layers.none { it.nodeType == LayerNodeType.VECTOR }) return true
    showActionToast(R.string.vector_ink_rasterize_all, R.drawable.ic_rasterize)
    return false
}

internal fun PaintViewModel.addVectorLayer() {
    if (collab.isActive) {
        showActionToast(R.string.collab_layer_type_unsupported, R.drawable.ic_lock)
        return
    }
    discardTransientTransformSelection()
    clearLayerSelection()
    val name = getString(R.string.layer_type_vector)
    val insertion = newLayerInsertion()
    val panels = currentPaintingPanelIds()
    if (panels.isNotEmpty()) collapsedPanelIds = collapsedPanelIds - panels
    var added = false
    runLayerCore(after = {
        if (added) {
            notifyLayerChanged()
            vectorInkMode = VectorInkMode.DRAW
            applyTool(Tool.BRUSH.id)
        } else {
            showActionToast(R.string.vector_ink_failed, R.drawable.ic_shape_bezier)
        }
    }) {
        executeAddLayerSafely(panels.isNotEmpty()) {
            added = insertion.addLayer(name, LayerNodeType.VECTOR)
            if (!added) return@runLayerCore
        }
    }
}

/**
 * The view only appends to the active gesture. Publish a prefix under the lock
 * and copy at most one batch on the engine thread before releasing it. Closing
 * the stream makes reusing the view buffer safe even with pending callbacks.
 */
internal class VectorInkPreview(
    private val vm: PaintViewModel,
    private val layer: Long,
    private val source: FloatArray,
    private val size: Float,
    private val color: Int,
    private val mode: VectorInkMode,
    private val radius: Float,
) : Runnable {
    companion object {
        const val STRIDE = 7
        private const val BATCH = 64
        private val nextId = java.util.concurrent.atomic.AtomicLong()
    }

    val id = nextId.incrementAndGet()
    private val batch = FloatArray(BATCH * STRIDE)
    private var published = 1
    private var consumed = 1
    private var queued = false
    private var closed = false
    private var ready = false // engine thread only

    init {
        source.copyInto(batch, endIndex = STRIDE)
        vm.runCore {
            ready = sendBatch(batch, 0, 1)
        }
    }

    private fun sendBatch(data: FloatArray?, offset: Int, count: Int): Boolean =
        ReverieCoreBridge.previewVectorInk(layer, id, data, offset, count, size, color, mode.id, radius)

    @Synchronized
    fun publish(length: Int) {
        if (closed || length / STRIDE <= published) return
        published = length / STRIDE
        if (!queued) enqueue()
    }

    private fun enqueue() {
        val handler = vm.renderHandler ?: return
        vm.pendingCoreOps.incrementAndGet()
        queued = handler.post(this)
        if (!queued) vm.pendingCoreOps.decrementPositive()
    }

    override fun run() {
        vm.pendingCoreOps.decrementPositive()
        val offset: Int
        val count: Int
        synchronized(this) {
            if (closed || !ready) return
            offset = consumed
            count = minOf(BATCH, published - offset)
            source.copyInto(batch, 0, offset * STRIDE, (offset + count) * STRIDE)
            consumed += count
        }
        try {
            ready = sendBatch(batch, offset, count)
            vm.scheduleRender()
        } catch (e: Exception) {
            ready = false
            android.util.Log.e("ReverieCore", "Vector preview failed", e)
        }
        synchronized(this) {
            queued = false
            if (!closed && ready && published > consumed) enqueue()
        }
    }

    // Commit receives the complete array, including any unconsumed tail.
    @Synchronized
    fun close(cancel: Boolean) {
        if (closed) return
        closed = true
        if (cancel) vm.runCore { sendBatch(null, 0, 0) }
    }
}

internal fun PaintViewModel.commitVectorInk(
    layerId: Long,
    live: VectorInkPreview?,
    mode: VectorInkMode,
    samples: FloatArray,
    size: Float,
    argb: Int,
    radius: Float,
) {
    val stale = layers.getOrNull(currentLayerIndex)?.id != layerId || !currentLayerIsVector || collab.isActive
    live?.close(cancel = stale)
    if (stale) return
    var changed = false
    runCore(after = {
        if (changed) {
            notifyLayerChanged(forceThumbs = false, pixelChanged = true)
        } else if (mode != VectorInkMode.ERASE) {
            val message = when (mode) {
                VectorInkMode.JOIN -> R.string.vector_ink_join_hint
                VectorInkMode.DRAW -> R.string.vector_ink_failed
                else -> R.string.vector_ink_miss
            }
            showActionToast(message, R.drawable.ic_shape_bezier)
        }
    }) {
        changed = ReverieCoreBridge.editVectorInk(layerId, live?.id ?: 0L, mode.id, samples, size, argb, radius)
    }
}
