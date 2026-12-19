// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.perf

import android.graphics.Bitmap
import android.util.Log
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.ReverieCoreBridge as Core
import com.reverie.paint.core.inferBrushGroup
import java.io.File

/** Compare two strokes across the same yellow/blue boundary on an isolated test document. */
internal object PigmentWatercolorVerify {
    private const val TAG = "RP-Pigment"

    fun run(presets: Map<String, Int>, out: File) {
        val report = File(out, "watercolor.txt")
        report.writeText("")
        val image = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        val extra = setOf("Basic_mix", "Blender_Basic", "Blender_Smear")
        for ((name, index) in presets) {
            if (inferBrushGroup(name) != BrushGroupIds.WATERCOLOR && extra.none { name.endsWith(it) }) continue
            if (!Core.loadBrushPreset(index)) {
                report.appendText("load failed: $name\n")
                continue
            }
            Core.setToolMode(if ("Blender" in name) 3 else 0)
            Core.setPresetIsEraser(false)
            check(Core.setPigmentMixing(false))
            Core.setBrushOpacity(1.0)
            val layer = Core.currentLayerIndex()
            Core.setBrushColor("#ffff00")
            Core.fillLayer(layer)
            Core.selectPolygon(intArrayOf(600, 1200, 1200, 600), intArrayOf(0, 0, 900, 900), 4)
            Core.setBrushColor("#0000ff")
            Core.fillLayer(layer)
            Core.clearSelection()
            check(Core.pickColorAt(520, 220, true) == "#ffff00" && Core.pickColorAt(680, 220, true) == "#0000ff")
            Core.setBrushSize(140.0)
            // The two .myb presets have negative opacity offsets at light pressure.
            // Use their native full base value to avoid a completely dry test.
            val myPaint = Core.brushPresetPaintOpId(index) == "mypaintbrush"
            val pressure = if ("Wet_Knife_Plus" in name) .46f else .75f
            Core.setBrushOpacity(if (myPaint) 1.0 else .72)
            val off = stroke(220, false, pressure)
            val on = stroke(660, true, pressure)
            val result = "$name ${Core.brushPresetPaintOpId(index)} off=$off on=$on"
            report.appendText("$result\n")
            Log.i(TAG, result)
            if (name.matches(Regex("[a-zA-Z0-9()_ .-]+"))) {
                check(Core.renderLayerCanvas(layer, image))
                File(out, "$name.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            if (name == "Basic_wet" || name.endsWith("Blender_Basic") || name.endsWith("Wet_Circle")) {
                val color = Core.pickColorAt(610, 660, true)
                Core.undo()
                check(Core.pickColorAt(610, 660, true) == "#0000ff")
                Core.redo()
                check(Core.pickColorAt(610, 660, true) == color)
                check(on.first > off.first + 8) { result }
            }
        }
        Core.setToolMode(0)
        report.appendText("done\n")
    }

    private fun stroke(y: Int, enabled: Boolean, pressure: Float): Pair<Int, String> {
        check(Core.setPigmentMixing(enabled))
        val times = LongArray(20)
        val points = FloatArray(12)
        Core.touchStrokeStart(200.0, y.toDouble(), pressure.toDouble())
        for (i in times.indices) {
            for (k in 0..3) {
                points[3 * k] = 200f + (i * 4 + k + 1) * 10
                points[3 * k + 1] = y.toFloat()
                points[3 * k + 2] = pressure
            }
            val start = System.nanoTime()
            Core.touchStrokeMoveBatch(points, 4)
            times[i] = (System.nanoTime() - start) / 1000
        }
        Core.touchStrokeEnd()
        times.sort()
        var green = 0
        var sample = ""
        for (x in 220..980 step 5) {
            val color = Core.pickColorAt(x, y, true) ?: continue
            val excess = color.substring(3, 5).toInt(16) - color.substring(1, 3).toInt(16)
            if (excess > green) {
                green = excess
                sample = "$color@$x"
            }
        }
        return green to "$sample p50/p95=${times[10]}/${times[18]}us"
    }
}
