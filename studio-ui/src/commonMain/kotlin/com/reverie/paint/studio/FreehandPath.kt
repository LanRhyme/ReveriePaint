// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Path
import com.reverie.paint.model.SelectionShape

/** Freehand lassos and enclosures sample in document pixels. Only the native edit needs integer coordinates. */
class FreehandPath(val document: StudioDocument) {
    private var samples = FloatArray(128)
    private var size by mutableIntStateOf(0)
    private var rendered = 0
    private var path: Path? = null
    var overflow = false
        private set

    fun append(x: Float, y: Float): Boolean {
        if (!x.isFinite() || !y.isFinite() || document.width <= 0 || document.height <= 0) return false
        val px = x.coerceIn(0f, document.width.toFloat())
        val py = y.coerceIn(0f, document.height.toFloat())
        val i = size
        if (i > 0 && !SelectionShape.shouldSample(px, py, samples[i - 2], samples[i - 1])) return false
        if (i >= SelectionShape.MAX_POINTS * 2) {
            overflow = true
            return false
        }
        if (i == samples.size) samples = samples.copyOf(i * 2)
        samples[i] = px
        samples[i + 1] = py
        size = i + 2
        return true
    }

    /** A fixed-length view keeps earlier selection previews stable without copying a growing list. */
    internal fun snapshot(): SelectionShape.Lasso {
        val buffer = samples
        return SelectionShape.Lasso(object : AbstractList<Int>() {
            override val size = this@FreehandPath.size
            override fun get(index: Int): Int {
                if (index !in indices) throw IndexOutOfBoundsException()
                return buffer[index].toInt()
            }
        })
    }

    /** Keep the floating-point contour for display. Rebuild once per drawn change, never on a dash-only tick. */
    internal fun outline(): Path? {
        val used = size
        if (used < 4) return null
        val result = path ?: Path().also { path = it }
        if (rendered == used) return result
        result.reset()
        result.moveTo(samples[0], samples[1])
        for (i in 2 until used step 2) result.lineTo(samples[i], samples[i + 1])
        result.close()
        rendered = used
        return result
    }

    fun pack(): IntArray? {
        val used = size
        if (overflow || used < 6) return null
        return IntArray(used) { samples[it].toInt() }
    }
}
