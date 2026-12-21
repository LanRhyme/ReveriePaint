/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.canvas

import androidx.compose.ui.graphics.Color
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.showActionToast
import com.reverie.paint.core.updateBrushColor

/** One request in flight per gesture. Only the main thread writes the next coordinates.
 * The posted coordinates stay frozen until the render thread posts its answer back. */
internal class LayerColorSampler(private val view: CanvasTouchView, private val vm: PaintViewModel) {
    private val document = vm.documentTasks
    private var x = 0
    private var y = 0
    private var source = 0
    private var postedX = 0
    private var postedY = 0
    private var postedSource = 0
    private var argb = 0
    private var pending = false
    private var completion: ((Color) -> Unit)? = null

    private val deliver = Runnable {
        if (view.layerSampler !== this || view.vm !== vm || vm.documentTasks !== document) return@Runnable
        pending = false
        if (postedX != x || postedY != y || postedSource != source) {
            // Keep the loupe live during fast moves. Only the last request can commit the pick.
            if (completion == null && postedSource == source && source == vm.pickerSampleLayers) {
                view.pickerCurrentColor?.value = Color(argb)
            }
            submit()
        } else {
            publish(if (source == vm.pickerSampleLayers) Color(argb) else Color.Transparent)
        }
    }

    private val read = Runnable {
        argb = try {
            ReverieCoreBridge.pickLayerArgb(postedX, postedY, postedSource)
        } catch (e: LinkageError) {
            android.util.Log.e("ReverieCore", "Layer sampler unavailable", e)
            0
        }
        vm.mainHandler.post(deliver)
    }

    fun request(docX: Int, docY: Int, mode: Int) {
        x = docX
        y = docY
        source = mode
        if (!pending) submit()
    }

    private fun submit() {
        postedX = x
        postedY = y
        postedSource = source
        pending = vm.renderHandler?.post(read) == true
        if (!pending) publish(Color.Transparent)
    }

    private fun publish(color: Color) {
        view.pickerCurrentColor?.value = color
        val done = completion ?: return
        view.layerSampler = null
        done(color)
    }

    fun finish(onReady: (Color) -> Unit) {
        completion = onReady
        if (!pending) publish(view.pickerCurrentColor?.value ?: Color.Transparent)
    }
}

internal fun CanvasTouchView.commitPickedColor(v: PaintViewModel, minAlpha: Float, after: (Boolean) -> Unit) {
    fun commit(color: Color) {
        val sampled = color.alpha > minAlpha
        if (sampled) {
            val r = (color.red * 255).toInt().coerceIn(0, 255)
            val g = (color.green * 255).toInt().coerceIn(0, 255)
            val b = (color.blue * 255).toInt().coerceIn(0, 255)
            v.updateBrushColor(String.format("#%02X%02X%02X", r, g, b))
            v.showActionToast(R.string.canvas_toast_color_picked, R.drawable.ic_picker)
        }
        after(sampled)
    }
    val sampler = layerSampler
    if (sampler != null) sampler.finish(::commit) else commit(pickerCurrentColor?.value ?: Color.Transparent)
}
