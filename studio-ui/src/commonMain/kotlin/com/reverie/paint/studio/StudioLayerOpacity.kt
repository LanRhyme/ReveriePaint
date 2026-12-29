// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import kotlin.time.TimeSource

fun StudioDocument.canEditMaskOpacity(index: Int): Boolean {
    val layer = layers.getOrNull(index) ?: return false
    return layer.supportsPaint && layer.node.hasMask && layer.node.maskSelected &&
        !layer.node.maskLocked && unlocked(index)
}

fun StudioDocument.canStepLayerOpacity(): Boolean {
    val layer = current ?: return false
    return if (layer.node.maskSelected) canEditMaskOpacity(active) else !layer.isBackground && unlocked(active)
}

/** One canvas preview at a time. A cancelled contact stays inert until the control releases it. */
class StudioLayerOpacity internal constructor(private val state: StudioState) {
    var onPreview: (LayerEdit.Opacity?) -> Unit = {}
    private val clock = TimeSource.Monotonic.markNow()
    private var active: Drag? = null
    val dragging get() = active != null

    fun begin(index: Int, layerId: Long, inline: Boolean = false): Drag {
        val layer = state.document.layers.getOrNull(index)
        val drag = Drag(index, inline)
        if (!state.busy && layer?.id == layerId && !layer.isBackground &&
            (!layer.node.maskSelected || state.document.canEditMaskOpacity(index))
        ) {
            cancel()
            active = drag
        }
        return drag
    }

    /** Flush the latest input, including changes skipped by the preview throttle. */
    fun finish(edit: (LayerEdit.Opacity) -> Unit) {
        active?.finish(edit)
    }

    fun cancel(): Boolean {
        val drag = active ?: return false
        drag.cancel()
        return true
    }

    inner class Drag internal constructor(private val index: Int, inline: Boolean) {
        private val document = state.document
        private val layer = document.layers.getOrNull(index)
        private val mask = layer?.node?.maskSelected == true
        private val original = layer?.targetOpacity ?: 255
        private val interval = if (inline) 40L else 50L
        // A transparency mask uses its selection for projection. Never preview its node opacity on the host.
        private val preview = !mask && (!inline || layer?.node?.adjustment != true)
        private var lastPreview: Long? = null
        var value by mutableIntStateOf(original)
            private set

        private fun current(): Boolean {
            if (active !== this) return false
            if (!state.busy && state.document === document) return true
            cancel()
            return false
        }

        internal fun changePercent(percent: Int) {
            // 127 and 128 both read as 50%. Scrubbing back must restore the exact starting byte.
            change(if (percent == original.opacityPercent()) original else (percent * 255f / 100).roundToInt())
        }

        fun change(next: Int, nowMillis: Long = clock.elapsedNow().inWholeMilliseconds) {
            if (!current()) return
            val opacity = next.coerceIn(0, 255)
            if (opacity == value) return
            value = opacity
            if (!preview) return
            val last = lastPreview
            if (last != null && nowMillis - last < interval) return
            lastPreview = nowMillis
            onPreview(LayerEdit.Opacity(index, opacity))
        }

        fun finish(edit: (LayerEdit.Opacity) -> Unit) {
            if (current()) end(edit)
        }

        fun cancel() {
            if (active === this) end(null)
        }

        private fun end(edit: ((LayerEdit.Opacity) -> Unit)?) {
            active = null
            val result = value
            value = original
            try {
                // Let the host retain the preview until it publishes the committed tiles.
                if (result != original) edit?.invoke(LayerEdit.Opacity(index, result, mask))
            } finally {
                if (lastPreview != null) onPreview(null)
            }
        }
    }
}

internal fun Int.opacityPercent() = (this * 100f / 255).roundToInt()
