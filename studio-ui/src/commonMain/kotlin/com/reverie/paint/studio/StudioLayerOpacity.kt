// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.document.LayerStroke
import kotlin.math.roundToInt
import kotlin.time.TimeSource

fun StudioDocument.canEditMaskOpacity(index: Int): Boolean = canModifySelectedMask(index)

fun StudioDocument.canStepLayerOpacity(): Boolean {
    val layer = current ?: return false
    return if (layer.node.maskSelected) canEditMaskOpacity(active) else !layer.isBackground && unlocked(active)
}

enum class StrokeParameter(val range: IntRange) {
    Size(1..100), Opacity(0..100);

    fun read(style: LayerStroke) = if (this == Size) style.size else style.opacity
    fun set(style: LayerStroke, value: Int) =
        if (this == Size) style.copy(size = value.coerceIn(range)) else style.copy(opacity = value.coerceIn(range))
}

/** One preview owner across all layer sliders. A cancelled contact stays inert until physical release. */
class StudioLayerSliders internal constructor(private val state: StudioState) {
    var onPreview: (LayerEdit.Preview?) -> Unit = {}
    private val clock = TimeSource.Monotonic.markNow()
    private var active: Drag<out LayerEdit.Preview>? = null
    val dragging get() = active != null

    internal fun <T : LayerEdit.Preview> begin(
        enabled: Boolean, original: Int, range: IntRange, interval: Long, preview: ((T?) -> Unit)?, edit: (Int) -> T,
    ): Drag<T> {
        val drag = Drag(original, range, interval, preview, edit)
        if (enabled && !state.busy) {
            cancel()
            active = drag
        }
        return drag
    }

    fun beginStroke(index: Int, layerId: Long, parameter: StrokeParameter): Drag<LayerEdit.Stroke>? {
        val doc = state.document
        if (state.busy || !doc.canEditStroke(index, layerId)) return null
        val style = doc.layers[index].node.stroke ?: return null
        return begin<LayerEdit.Stroke>(true, parameter.read(style), parameter.range, 50, { onPreview(it) }) {
            LayerEdit.Stroke(index, layerId, parameter.set(style, it))
        }
    }

    /** Flush even the input skipped by the preview throttle before a document switch or save. */
    fun finish(edit: (LayerEdit.Preview) -> Unit) {
        active?.finish(edit)
    }

    fun cancel(): Boolean {
        val drag = active ?: return false
        drag.cancel()
        return true
    }

    inner class Drag<T : LayerEdit.Preview> internal constructor(
        internal val original: Int, private val range: IntRange, private val interval: Long,
        private val preview: ((T?) -> Unit)?, private val build: (Int) -> T,
    ) {
        private val document = state.document
        private var lastPreview: Long? = null
        var value by mutableIntStateOf(original)
            private set

        private fun current(): Boolean {
            if (active !== this) return false
            if (!state.busy && state.document === document) return true
            cancel()
            return false
        }

        fun change(next: Int, nowMillis: Long = clock.elapsedNow().inWholeMilliseconds) {
            if (!current()) return
            val bounded = next.coerceIn(range)
            if (bounded == value) return
            value = bounded
            if (preview == null) return
            val last = lastPreview
            if (last != null && nowMillis - last < interval) return
            lastPreview = nowMillis
            preview.invoke(build(bounded))
        }

        fun finish(edit: (T) -> Unit) {
            if (current()) end(edit)
        }

        fun cancel() {
            if (active === this) end(null)
        }

        private fun end(edit: ((T) -> Unit)?) {
            active = null
            val result = value
            value = original
            try {
                // Let the host retain the preview until it publishes the committed tiles.
                if (result != original) edit?.invoke(build(result))
            } finally {
                if (lastPreview != null) preview?.invoke(null)
            }
        }
    }
}

class StudioLayerOpacity internal constructor(private val state: StudioState) {
    var onPreview: (LayerEdit.Opacity?) -> Unit = { state.layerSliders.onPreview(it) }
    val dragging get() = state.layerSliders.dragging
    fun cancel() = state.layerSliders.cancel()

    fun begin(index: Int, layerId: Long, inline: Boolean = false): StudioLayerSliders.Drag<LayerEdit.Opacity> {
        val layer = state.document.layers.getOrNull(index)
        val mask = layer?.node?.maskSelected == true
        val enabled = layer?.id == layerId && !layer.isBackground && (!mask || state.document.canEditMaskOpacity(index))
        // A mask uses its selection for projection. Never preview its node opacity on the host.
        val preview = !mask && (!inline || layer?.node?.adjustment != true)
        return state.layerSliders.begin<LayerEdit.Opacity>(
            enabled, layer?.targetOpacity ?: 255, 0..255, if (inline) 40 else 50,
            if (preview) ({ onPreview(it) }) else null,
        ) { LayerEdit.Opacity(index, it, mask) }
    }
}

internal fun StudioLayerSliders.Drag<out LayerEdit.Preview>.changePercent(percent: Int) {
    // 127 and 128 both read as 50%. Scrubbing back must restore the exact starting byte.
    change(if (percent == original.opacityPercent()) original else (percent * 255f / 100).roundToInt())
}

internal fun Int.opacityPercent() = (this * 100f / 255).roundToInt()
