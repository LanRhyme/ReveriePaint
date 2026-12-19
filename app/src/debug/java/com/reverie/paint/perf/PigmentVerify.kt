// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.perf

import android.util.Log
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge as Core
import com.reverie.paint.core.runCore
import java.io.File

/** Debug receiver only. Requires a fresh, disposable 1200x900 canvas. */
internal object PigmentVerify {
    private const val TAG = "RP-Pigment"

    fun run(vm: PaintViewModel, out: File, mode: String?) {
        vm.runCore {
            runCatching {
                check(Core.docWidth() == 1200 && Core.docHeight() == 900 && !Core.pigmentMixing())
                Log.i(TAG, "count=" + Core.brushPresetCount())
                val presets = (0 until Core.brushPresetCount()).associateBy { Core.brushPresetName(it) }
                if (mode == "collab") {
                    check(Core.loadBrushPreset(presets.entries.first { "Basic-2_Opacity" in it.key }.value))
                    checkCollab(out)
                    return@runCatching
                }
                if (mode == "watercolor") {
                    PigmentWatercolorVerify.run(presets, out)
                    Log.i(TAG, "watercolor done")
                    return@runCatching
                }
                val names = listOf("Basic-1", "Basic-5_Size_Opacity", "Marker_Plain", "Basic-2_Opacity")
                for (name in names) {
                    val index = presets.entries.first { name in it.key }.value
                    check(Core.loadBrushPreset(index))
                    Core.setToolMode(0)
                    Core.setPresetIsEraser(false)
                    Core.setBrushCompositeOp("normal")
                    Core.setBrushSize(100.0)
                    Core.setBrushOpacity(1.0)
                    Core.setBrushColor("#ffff00")
                    Core.fillLayer(Core.currentLayerIndex())
                    Core.setBrushColor("#0000ff")
                    Core.setBrushOpacity(0.5)
                    val moving = Core.brushPresetPaintOpId(index) == "mypaintbrush"
                    fun dab(x: Int, enabled: Boolean) {
                        check(Core.setPigmentMixing(enabled))
                        if (moving) {
                            Core.touchStrokeStart(x - 90.0, 400.0, .55)
                            for (j in -8..9) Core.touchStrokeMove(x + j * 10.0, 400.0, .55)
                        } else {
                            Core.touchStrokeStart(x.toDouble(), 400.0, 1.0)
                        }
                        Core.touchStrokeEnd()
                    }
                    fun sample(x: Int) = Core.pickColorAt(x, 400, true)
                    fun strip(x: Int) = (-50..50 step 10).map { Core.pickColorAt(x, 400 + it, true) }
                    dab(200, false)
                    dab(600, true)
                    if (moving) Log.i(TAG, "MyPaint off=${strip(200)} on=${strip(600)}")
                    val before = sample(600)
                    Core.undo()
                    val undone = sample(600)
                    Core.redo()
                    val redone = sample(600)
                    check(undone == "#ffff00" && redone == before)
                    check(before != sample(200) && before != undone)
                    Log.i(TAG, "$name op=${Core.brushPresetPaintOpId(index)} off=${sample(200)} " +
                        "on=$before undo=$undone redo=$redone")
                }
                checkOverlay()
                val file = File(out, "mix.revp")
                check(Core.saveRevp(file.absolutePath))
                check(Core.setPigmentMixing(false))
                check(Core.loadRevp(file.absolutePath) && Core.pigmentMixing())
                Log.i(TAG, "save/load pass")
                for (preset in listOf("Basic-2_Opacity", "Basic-3_Flow")) {
                    check(Core.loadBrushPreset(presets.entries.first { preset in it.key }.value))
                    Log.i(TAG, "benchmark $preset")
                    benchmark()
                }
                Log.i(TAG, "done")
            }.onFailure { Log.e(TAG, "failed", it) }
        }
    }

    /** Local host only. The long stroke crosses three patch columns. */
    private fun checkCollab(out: File) {
        Core.setToolMode(0)
        Core.setPresetIsEraser(false)
        Core.setBrushCompositeOp("normal")
        Core.setBrushSize(64.0)
        Core.setBrushOpacity(1.0)
        Core.setBrushColor("#ffff00")
        Core.fillLayer(Core.currentLayerIndex())
        Core.setBrushOpacity(0.5)
        Core.setBrushColor("#0000ff")
        val config = """{"meshPort":39761,"stunServers":["127.0.0.1"],"stunServersV6":["::1"]}"""
        check(!Core.collabIsActive())
        check(Core.collabStartSession("mix-check", "host", "host", "host", config, out.absolutePath))
        try {
            check(Core.collabCanEditCurrentLayer())
            check(Core.setPigmentMixing(true))
            Core.touchStrokeStart(40.0, 300.0, 1.0)
            for (x in 50..1160 step 10) Core.touchStrokeMove(x.toDouble(), 300.0, 1.0)
            Core.touchStrokeEnd()
            fun samples() = listOf(120, 700, 1100).map { Core.pickColorAt(it, 300, true) }
            val expected = samples()
            check(expected.all { it != null && it != "#ffff00" && it != "#808080" })
            check(Core.undoCount() == 1)
            check(Core.setPigmentMixing(false))
            Core.undo()
            check(samples().all { it == "#ffff00" } && Core.redoCount() == 1)
            Core.redo()
            check(samples() == expected)
            Log.i(TAG, "collab multi-tile undo/redo pass: $expected")
        } finally {
            Core.collabStopSession()
            Core.setProjectCollabMeta(false, "")
        }
    }

    private fun checkOverlay() {
        val layer = Core.currentLayerIndex()
        Core.setBrushOpacity(1.0)
        Core.setBrushColor("#ffff00")
        Core.fillLayer(layer)
        Core.setBrushOpacity(0.5)
        Core.setBrushColor("#0000ff")
        fun sample(x: Int) = Core.pickColorAt(x, 300, true)
        fun tap(x: Int) {
            Core.touchStrokeStart(x.toDouble(), 300.0, 1.0)
            Core.touchStrokeEnd()
        }
        Core.touchStrokeStart(200.0, 300.0, 1.0)
        check(Core.setPigmentMixing(false))
        Core.touchStrokeEnd()
        tap(400)
        val mixed = sample(200)
        check(mixed != sample(400) && sample(400) == "#808080")
        check(Core.setPigmentMixing(true))
        Core.setLayerAlphaLocked(layer, true)
        tap(600)
        check(sample(600) == mixed)
        Core.setLayerAlphaLocked(layer, false)
        Core.selectPolygon(intArrayOf(700, 900, 900, 700), intArrayOf(200, 200, 400, 400), 4)
        tap(800)
        tap(1000)
        check(sample(800) == mixed && sample(1000) == "#ffff00")
        Core.clearSelection()
        Core.clearLayerToTransparent(layer)
        tap(600)
        check(sample(600) == "#0000ff")
        Core.setToolMode(1)
        Core.setBrushOpacity(1.0)
        tap(600)
        check(sample(600).isNullOrEmpty())
        Core.setToolMode(0)
        Core.setBrushColor("#ffff00")
        Core.fillLayer(layer)
        Log.i(TAG, "stroke snapshot, lock, selection, transparent base and erase pass")
    }

    private fun benchmark() {
        for (size in listOf(50, 150, 400)) {
            Core.setBrushSize(size.toDouble())
            Core.setBrushOpacity(0.5)
            for (enabled in listOf(false, true, true, false)) {
                check(Core.setPigmentMixing(enabled))
                val times = LongArray(40)
                val ends = LongArray(4)
                val points = FloatArray(12)
                for (i in 0..3) {
                    Core.setBrushColor(if (i % 2 == 0) "#1260fb" else "#fede12")
                    Core.touchStrokeStart(300.0, 400.0, 1.0)
                    for (j in 0..9) {
                        for (k in 0..3) {
                            points[3 * k] = 300f + (j * 4 + k + 1) * 15
                            points[3 * k + 1] = 400f
                            points[3 * k + 2] = 1f
                        }
                        val start = System.nanoTime()
                        Core.touchStrokeMoveBatch(points, 4)
                        times[i * 10 + j] = System.nanoTime() - start
                    }
                    val end = System.nanoTime()
                    Core.touchStrokeEnd()
                    ends[i] = System.nanoTime() - end
                }
                times.sort()
                ends.sort()
                Log.i(TAG, "pen up us=${ends.map { it / 1000 }}")
                Log.i(TAG, "size=$size enabled=$enabled batch us p50=${times[20] / 1000} p95=${times[37] / 1000}")
            }
        }
    }
}
